// Copyright (C) 2026 The Akshar Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

//! Transport abstraction separating [`HostService`] from Windows Named Pipes so
//! the full multi-context host runs and is stress-tested on Linux over in-memory
//! channels and Unix domain sockets.

use std::io::Cursor;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{mpsc, Arc};
use std::thread;
use std::time::Duration;

use akshar_win_proto::{
    decode_request, decode_response, encode_request, encode_response, read_frame, ProtoError,
    Request, RequestFrame, Response, ResponseFrame,
};

use crate::service::HostService;

static NEXT_CONN_ID: AtomicU64 = AtomicU64::new(1);

/// Bidirectional framed connection between one client and [`HostService`].
pub trait FrameStream: Send {
    /// Reads the next unprefixed frame body. Returns `Ok(None)` on clean EOF.
    fn read_frame_body(&mut self) -> Result<Option<Vec<u8>>, ProtoError>;

    /// Writes a length-prefixed encoded frame.
    fn write_encoded_frame(&mut self, encoded: &[u8]) -> Result<(), ProtoError>;
}

/// Listener accepting incoming client [`FrameStream`] connections.
pub trait TransportListener: Send {
    /// Accepts the next client connection, or `Ok(None)` if the listener closed or
    /// timed out waiting for shutdown.
    fn accept_next(
        &mut self,
        shutdown: &AtomicBool,
    ) -> Result<Option<Box<dyn FrameStream>>, ProtoError>;
}

/// Runs the request/response loop for a single client connection until EOF,
/// protocol error, or shutdown. Always cleans up that connection's contexts on exit.
pub fn serve_connection(service: Arc<HostService>, mut stream: Box<dyn FrameStream>) {
    let conn_id = NEXT_CONN_ID.fetch_add(1, Ordering::Relaxed);

    while !service.is_shutdown_requested() {
        let body = match stream.read_frame_body() {
            Ok(Some(b)) => b,
            Ok(None) => break,
            Err(_) => {
                // Malformed or truncated frame length: close connection cleanly without panicking.
                break;
            }
        };

        let resp_frame = match decode_request(&body) {
            Ok(req_frame) => {
                let response = service.handle_request(conn_id, req_frame.request);
                ResponseFrame {
                    seq: req_frame.seq,
                    response,
                }
            }
            Err(_) => ResponseFrame {
                seq: 0,
                response: Response::Error { code: 400 },
            },
        };

        let Ok(encoded) = encode_response(&resp_frame) else {
            break;
        };
        if stream.write_encoded_frame(&encoded).is_err() {
            break;
        }
    }

    service.cleanup_connection(conn_id);
}

/// Serves incoming connections from `listener` until `shutdown` or `service.is_shutdown_requested()`.
pub fn serve_listener(
    service: Arc<HostService>,
    listener: &mut dyn TransportListener,
    shutdown: Arc<AtomicBool>,
) {
    let mut workers = Vec::new();
    while !shutdown.load(Ordering::Acquire) && !service.is_shutdown_requested() {
        match listener.accept_next(&shutdown) {
            Ok(Some(stream)) => {
                let svc = Arc::clone(&service);
                if let Ok(handle) = thread::Builder::new()
                    .name(String::from("akshar-win-conn"))
                    .spawn(move || serve_connection(svc, stream))
                {
                    workers.push(handle);
                }
            }
            Ok(None) => {
                service.flush_learning_if_quiet();
            }
            Err(_) => {
                if shutdown.load(Ordering::Acquire) || service.is_shutdown_requested() {
                    break;
                }
                thread::sleep(Duration::from_millis(5));
            }
        }
    }

    service.request_shutdown();
    for h in workers {
        let _ = h.join();
    }
}

// -----------------------------------------------------------------------------
// In-memory framed transport for deterministic Linux tests (including kill/restart)
// -----------------------------------------------------------------------------

struct InMemoryServerStream {
    rx: mpsc::Receiver<Vec<u8>>,
    tx: mpsc::Sender<Vec<u8>>,
    killed: Arc<AtomicBool>,
}

impl FrameStream for InMemoryServerStream {
    fn read_frame_body(&mut self) -> Result<Option<Vec<u8>>, ProtoError> {
        loop {
            if self.killed.load(Ordering::Acquire) {
                return Ok(None);
            }
            match self.rx.recv_timeout(Duration::from_millis(10)) {
                Ok(raw_wire) => {
                    let mut cur = Cursor::new(raw_wire);
                    return read_frame(&mut cur).map(Some);
                }
                Err(mpsc::RecvTimeoutError::Timeout) => continue,
                Err(mpsc::RecvTimeoutError::Disconnected) => return Ok(None),
            }
        }
    }

    fn write_encoded_frame(&mut self, encoded: &[u8]) -> Result<(), ProtoError> {
        if self.killed.load(Ordering::Acquire) {
            return Err(ProtoError::Io(String::from("broken pipe")));
        }
        self.tx
            .send(encoded.to_vec())
            .map_err(|_| ProtoError::Io(String::from("broken pipe")))
    }
}

/// Client handle paired with an [`InMemoryListener`].
pub struct InMemoryClient {
    tx: mpsc::Sender<Vec<u8>>,
    rx: mpsc::Receiver<Vec<u8>>,
    killed: Arc<AtomicBool>,
    next_seq: u64,
}

impl InMemoryClient {
    /// Sends a request and waits up to `timeout` for its correlated response.
    pub fn call(&mut self, request: Request, timeout: Duration) -> Result<Response, ProtoError> {
        if self.killed.load(Ordering::Acquire) {
            return Err(ProtoError::Io(String::from("host killed")));
        }
        let seq = self.next_seq;
        self.next_seq = self.next_seq.wrapping_add(1);
        let encoded = encode_request(&RequestFrame { seq, request })?;
        self.tx
            .send(encoded)
            .map_err(|_| ProtoError::Io(String::from("disconnected")))?;

        let raw = self
            .rx
            .recv_timeout(timeout)
            .map_err(|_| ProtoError::Io(String::from("timed out")))?;
        let mut cur = Cursor::new(raw);
        let body = read_frame(&mut cur)?;
        let frame = decode_response(&body)?;
        if frame.seq != seq {
            return Err(ProtoError::Io(String::from("mismatched response seq")));
        }
        Ok(frame.response)
    }

    /// Sends raw arbitrary bytes (for malformed/truncated frame tests).
    pub fn send_raw_bytes(&mut self, bytes: Vec<u8>) -> Result<(), ProtoError> {
        self.tx
            .send(bytes)
            .map_err(|_| ProtoError::Io(String::from("disconnected")))
    }

    /// Reads a raw response with timeout (for malformed frame tests).
    pub fn recv_response(&mut self, timeout: Duration) -> Result<ResponseFrame, ProtoError> {
        let raw = self
            .rx
            .recv_timeout(timeout)
            .map_err(|_| ProtoError::Io(String::from("timed out")))?;
        let mut cur = Cursor::new(raw);
        let body = read_frame(&mut cur)?;
        decode_response(&body)
    }
}

/// Connector handle that opens new [`InMemoryClient`] connections to a live [`InMemoryListener`].
#[derive(Clone)]
pub struct InMemoryConnector {
    accept_tx: mpsc::Sender<Box<dyn FrameStream>>,
    killed: Arc<AtomicBool>,
}

impl InMemoryConnector {
    /// Opens a new client connection to the host if the host has not been killed.
    pub fn connect(&self) -> Result<InMemoryClient, ProtoError> {
        if self.killed.load(Ordering::Acquire) {
            return Err(ProtoError::Io(String::from("host unavailable")));
        }
        let (c2s_tx, c2s_rx) = mpsc::channel();
        let (s2c_tx, s2c_rx) = mpsc::channel();
        let server_stream = InMemoryServerStream {
            rx: c2s_rx,
            tx: s2c_tx,
            killed: Arc::clone(&self.killed),
        };
        self.accept_tx
            .send(Box::new(server_stream))
            .map_err(|_| ProtoError::Io(String::from("host unavailable")))?;
        Ok(InMemoryClient {
            tx: c2s_tx,
            rx: s2c_rx,
            killed: Arc::clone(&self.killed),
            next_seq: 1,
        })
    }

    /// Simulates sudden host death (all active connections fail immediately).
    pub fn kill_host(&self) {
        self.killed.store(true, Ordering::Release);
    }
}

/// In-memory [`TransportListener`] for Linux integration and fuzz testing.
pub struct InMemoryListener {
    accept_rx: mpsc::Receiver<Box<dyn FrameStream>>,
    killed: Arc<AtomicBool>,
}

impl InMemoryListener {
    pub fn new() -> (Self, InMemoryConnector) {
        let (accept_tx, accept_rx) = mpsc::channel();
        let killed = Arc::new(AtomicBool::new(false));
        (
            Self {
                accept_rx,
                killed: Arc::clone(&killed),
            },
            InMemoryConnector { accept_tx, killed },
        )
    }
}

impl TransportListener for InMemoryListener {
    fn accept_next(
        &mut self,
        shutdown: &AtomicBool,
    ) -> Result<Option<Box<dyn FrameStream>>, ProtoError> {
        if shutdown.load(Ordering::Acquire) || self.killed.load(Ordering::Acquire) {
            return Ok(None);
        }
        match self.accept_rx.recv_timeout(Duration::from_millis(15)) {
            Ok(stream) => Ok(Some(stream)),
            Err(mpsc::RecvTimeoutError::Timeout) => Ok(None),
            Err(mpsc::RecvTimeoutError::Disconnected) => Ok(None),
        }
    }
}

// -----------------------------------------------------------------------------
// Unix domain socket transport for real OS-socket Linux integration testing
// -----------------------------------------------------------------------------

#[cfg(unix)]
mod unix_transport {
    use std::io::ErrorKind;
    use std::os::unix::net::{UnixListener, UnixStream};
    use std::path::Path;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::time::Duration;

    use akshar_win_proto::{
        decode_response, encode_request, read_frame, write_frame, ProtoError, Request,
        RequestFrame, Response,
    };

    use super::{FrameStream, TransportListener};

    struct UnixFrameStream(UnixStream);

    impl FrameStream for UnixFrameStream {
        fn read_frame_body(&mut self) -> Result<Option<Vec<u8>>, ProtoError> {
            match read_frame(&mut self.0) {
                Ok(body) => Ok(Some(body)),
                Err(ProtoError::Io(ref msg))
                    if msg.contains("unexpected end of file")
                        || msg.contains("UnexpectedEof")
                        || msg.contains("broken pipe") =>
                {
                    Ok(None)
                }
                Err(err) => Err(err),
            }
        }

        fn write_encoded_frame(&mut self, encoded: &[u8]) -> Result<(), ProtoError> {
            write_frame(&mut self.0, encoded)
        }
    }

    /// Unix-socket [`TransportListener`] for real kernel IPC testing on Linux.
    pub struct UnixListenerTransport {
        listener: UnixListener,
    }

    impl UnixListenerTransport {
        pub fn bind(path: &Path) -> Result<Self, ProtoError> {
            let _ = std::fs::remove_file(path);
            let listener =
                UnixListener::bind(path).map_err(|e| ProtoError::Io(e.kind().to_string()))?;
            listener
                .set_nonblocking(true)
                .map_err(|e| ProtoError::Io(e.kind().to_string()))?;
            Ok(Self { listener })
        }
    }

    impl TransportListener for UnixListenerTransport {
        fn accept_next(
            &mut self,
            shutdown: &AtomicBool,
        ) -> Result<Option<Box<dyn FrameStream>>, ProtoError> {
            if shutdown.load(Ordering::Acquire) {
                return Ok(None);
            }
            match self.listener.accept() {
                Ok((stream, _)) => {
                    let _ = stream.set_nonblocking(false);
                    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
                    let _ = stream.set_write_timeout(Some(Duration::from_secs(5)));
                    Ok(Some(Box::new(UnixFrameStream(stream))))
                }
                Err(e) if e.kind() == ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(5));
                    Ok(None)
                }
                Err(e) => Err(ProtoError::Io(e.kind().to_string())),
            }
        }
    }

    /// Blocking client over a Unix domain socket for Linux integration tests.
    pub struct UnixClient {
        stream: UnixStream,
        next_seq: u64,
    }

    impl UnixClient {
        pub fn connect(path: &Path, timeout: Duration) -> Result<Self, ProtoError> {
            let stream =
                UnixStream::connect(path).map_err(|e| ProtoError::Io(e.kind().to_string()))?;
            stream
                .set_read_timeout(Some(timeout))
                .map_err(|e| ProtoError::Io(e.kind().to_string()))?;
            stream
                .set_write_timeout(Some(timeout))
                .map_err(|e| ProtoError::Io(e.kind().to_string()))?;
            Ok(Self {
                stream,
                next_seq: 1,
            })
        }

        pub fn call(&mut self, request: Request) -> Result<Response, ProtoError> {
            let seq = self.next_seq;
            self.next_seq = self.next_seq.wrapping_add(1);
            let encoded = encode_request(&RequestFrame { seq, request })?;
            write_frame(&mut self.stream, &encoded)?;
            let body = read_frame(&mut self.stream)?;
            let frame = decode_response(&body)?;
            if frame.seq != seq {
                return Err(ProtoError::Io(String::from("mismatched response seq")));
            }
            Ok(frame.response)
        }
    }
}

#[cfg(unix)]
pub use unix_transport::{UnixClient, UnixListenerTransport};
