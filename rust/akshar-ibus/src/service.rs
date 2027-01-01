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

//! D-Bus service objects (`org.freedesktop.IBus.Factory`, `org.freedesktop.IBus.Engine`,
//! and `org.freedesktop.IBus.Service`) implemented directly over `zbus`.

use std::sync::Arc;

use tokio::sync::{mpsc, oneshot, watch};
use zbus::object_server::SignalEmitter;
use zbus::zvariant::{OwnedObjectPath, OwnedValue, Value};
use zbus::{interface, Connection};

use crate::actor::{EngineCmd, EngineHub, OutboundSignal, SignalSink};
use crate::protocol::{
    ibus_component_variant, parse_ibus_text, IBUS_COMPONENT_NAME, IBUS_FACTORY_PATH,
    IBUS_PATH_IBUS, IBUS_SERVICE_IBUS,
};

/// Options controlling how [`serve_ibus_engine`] binds onto a D-Bus connection.
#[derive(Debug, Clone)]
pub struct ServeOptions {
    /// D-Bus bus address (private IBus bus or test bus).
    pub address: String,
    /// Well-known D-Bus name to acquire (default `org.freedesktop.IBus.Akshar`).
    pub bus_name: String,
    /// When `true`, call `org.freedesktop.IBus.RegisterComponent` after exporting the factory.
    pub register_component: bool,
    /// Executable path reported in `IBusComponent` when `register_component` is `true`.
    pub exec_path: String,
}

impl Default for ServeOptions {
    fn default() -> Self {
        Self {
            address: String::new(),
            bus_name: String::from(IBUS_COMPONENT_NAME),
            register_component: false,
            exec_path: String::from("/usr/libexec/ibus-engine-akshar --ibus"),
        }
    }
}

/// D-Bus `org.freedesktop.IBus.Factory` implementation exported at `/org/freedesktop/IBus/Factory`.
struct IbusFactoryService {
    hub: Arc<EngineHub>,
    conn: Connection,
}

#[interface(name = "org.freedesktop.IBus.Factory")]
impl IbusFactoryService {
    async fn create_engine(&self, engine_name: &str) -> zbus::fdo::Result<OwnedObjectPath> {
        let _ = engine_name;
        let id = self.hub.next_instance_id();
        let path_str = format!("/org/freedesktop/IBus/Engine/{id}");
        let object_path = OwnedObjectPath::try_from(path_str.clone())
            .map_err(|e| zbus::fdo::Error::Failed(format!("invalid engine path: {e}")))?;

        let conn_for_sink = self.conn.clone();
        let path_for_sink = object_path.clone();
        let sink: SignalSink = Arc::new(move |signal: OutboundSignal| {
            let conn = conn_for_sink.clone();
            let path = path_for_sink.clone();
            Box::pin(async move {
                emit_signal_on_object(&conn, &path, signal).await;
            })
        });

        let cmd_tx = self.hub.spawn_engine_actor(sink);
        let engine_iface = IbusEngineDbus {
            cmd_tx: cmd_tx.clone(),
        };
        let service_iface = IbusEngineLifecycle {
            cmd_tx,
            conn: self.conn.clone(),
            object_path: object_path.clone(),
        };

        let server = self.conn.object_server();
        server
            .at(&object_path, engine_iface)
            .await
            .map_err(|e| zbus::fdo::Error::Failed(format!("export engine failed: {e}")))?;
        server
            .at(&object_path, service_iface)
            .await
            .map_err(|e| zbus::fdo::Error::Failed(format!("export service failed: {e}")))?;

        Ok(object_path)
    }
}

/// D-Bus `org.freedesktop.IBus.Service` implementation on `/org/freedesktop/IBus/Factory`.
struct IbusFactoryLifecycle {
    shutdown_tx: watch::Sender<bool>,
}

#[interface(name = "org.freedesktop.IBus.Service")]
impl IbusFactoryLifecycle {
    async fn destroy(&self) {
        let _ = self.shutdown_tx.send(true);
    }
}

/// D-Bus `org.freedesktop.IBus.Service` implementation on `/org/freedesktop/IBus/Engine/<id>`.
struct IbusEngineLifecycle {
    cmd_tx: mpsc::UnboundedSender<EngineCmd>,
    conn: Connection,
    object_path: OwnedObjectPath,
}

#[interface(name = "org.freedesktop.IBus.Service")]
impl IbusEngineLifecycle {
    async fn destroy(&self) {
        let (tx, rx) = oneshot::channel();
        if self.cmd_tx.send(EngineCmd::Destroy { reply: tx }).is_ok() {
            let _ = rx.await;
        }
        let server = self.conn.object_server();
        let _ = server.remove::<IbusEngineDbus, _>(&self.object_path).await;
        let _ = server
            .remove::<IbusEngineLifecycle, _>(&self.object_path)
            .await;
    }
}

/// D-Bus `org.freedesktop.IBus.Engine` implementation exported per engine instance.
pub(crate) struct IbusEngineDbus {
    cmd_tx: mpsc::UnboundedSender<EngineCmd>,
}

#[interface(name = "org.freedesktop.IBus.Engine")]
impl IbusEngineDbus {
    async fn process_key_event(&self, keyval: u32, keycode: u32, state: u32) -> bool {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::ProcessKeyEvent {
                keyval,
                keycode,
                state,
                reply: tx,
            })
            .is_err()
        {
            return false;
        }
        rx.await.unwrap_or(false)
    }

    async fn focus_in(&self) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::FocusIn {
                ic_path: String::new(),
                client: String::new(),
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn focus_in_id(&self, object_path: &str, client: &str) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::FocusIn {
                ic_path: object_path.to_owned(),
                client: client.to_owned(),
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn focus_out(&self) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::FocusOut {
                ic_path: None,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn focus_out_id(&self, object_path: &str) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::FocusOut {
                ic_path: Some(object_path.to_owned()),
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn reset(&self) {
        let (tx, rx) = oneshot::channel();
        if self.cmd_tx.send(EngineCmd::Reset { reply: tx }).is_ok() {
            let _ = rx.await;
        }
    }

    async fn enable(&self) {
        let (tx, rx) = oneshot::channel();
        if self.cmd_tx.send(EngineCmd::Enable { reply: tx }).is_ok() {
            let _ = rx.await;
        }
    }

    async fn disable(&self) {
        let (tx, rx) = oneshot::channel();
        if self.cmd_tx.send(EngineCmd::Disable { reply: tx }).is_ok() {
            let _ = rx.await;
        }
    }

    async fn set_cursor_location(&self, _x: i32, _y: i32, _w: i32, _h: i32) {}

    async fn set_capabilities(&self, caps: u32) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::SetCapabilities { caps, reply: tx })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn set_surrounding_text(&self, text: OwnedValue, cursor_pos: u32, anchor_pos: u32) {
        let Some(parsed) = parse_ibus_text(&text) else {
            return;
        };
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::SetSurroundingText {
                text: parsed,
                cursor_pos,
                anchor_pos,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn candidate_clicked(&self, index: u32, button: u32, _state: u32) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::CandidateClicked {
                index,
                button,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn cursor_up(&self) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::CursorMove {
                delta: -1,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn cursor_down(&self) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::CursorMove {
                delta: 1,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn page_up(&self) {
        self.cursor_up().await;
    }

    async fn page_down(&self) {
        self.cursor_down().await;
    }

    async fn property_activate(&self, name: &str, state: u32) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::PropertyActivate {
                name: name.to_owned(),
                state,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    async fn property_show(&self, _name: &str) {}

    async fn property_hide(&self, _name: &str) {}

    async fn process_hand_writing_event(&self, _coordinates: Vec<f64>) {}

    async fn cancel_hand_writing(&self, _n_strokes: u32) {}

    #[zbus(property)]
    async fn focus_id(&self) -> (bool,) {
        (true,)
    }

    #[zbus(property)]
    async fn active_surrounding_text(&self) -> (bool,) {
        (true,)
    }

    #[zbus(property)]
    async fn content_type(&self) -> (u32, u32) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::GetContentType { reply: tx })
            .is_ok()
        {
            rx.await.unwrap_or((0, 0))
        } else {
            (0, 0)
        }
    }

    #[zbus(property)]
    async fn set_content_type(&self, val: (u32, u32)) {
        let (tx, rx) = oneshot::channel();
        if self
            .cmd_tx
            .send(EngineCmd::SetContentType {
                purpose: val.0,
                hints: val.1,
                reply: tx,
            })
            .is_ok()
        {
            let _ = rx.await;
        }
    }

    #[zbus(signal)]
    async fn commit_text(emitter: &SignalEmitter<'_>, text: Value<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn update_preedit_text(
        emitter: &SignalEmitter<'_>,
        text: Value<'_>,
        cursor_pos: u32,
        visible: bool,
        mode: u32,
    ) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn show_preedit_text(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn hide_preedit_text(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn update_auxiliary_text(
        emitter: &SignalEmitter<'_>,
        text: Value<'_>,
        visible: bool,
    ) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn show_auxiliary_text(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn hide_auxiliary_text(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn update_lookup_table(
        emitter: &SignalEmitter<'_>,
        table: Value<'_>,
        visible: bool,
    ) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn show_lookup_table(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn hide_lookup_table(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn forward_key_event(
        emitter: &SignalEmitter<'_>,
        keyval: u32,
        keycode: u32,
        state: u32,
    ) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn delete_surrounding_text(
        emitter: &SignalEmitter<'_>,
        offset: i32,
        nchars: u32,
    ) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn require_surrounding_text(emitter: &SignalEmitter<'_>) -> zbus::Result<()>;

    #[zbus(signal)]
    async fn register_properties(emitter: &SignalEmitter<'_>, props: Value<'_>)
        -> zbus::Result<()>;

    #[zbus(signal)]
    async fn update_property(emitter: &SignalEmitter<'_>, prop: Value<'_>) -> zbus::Result<()>;
}

async fn emit_signal_on_object(conn: &Connection, path: &OwnedObjectPath, signal: OutboundSignal) {
    let Ok(iface_ref) = conn
        .object_server()
        .interface::<_, IbusEngineDbus>(path)
        .await
    else {
        return;
    };
    let emitter = iface_ref.signal_emitter();
    let _ = match signal {
        OutboundSignal::CommitText(text) => IbusEngineDbus::commit_text(emitter, text).await,
        OutboundSignal::UpdatePreeditText {
            text,
            cursor_pos,
            visible,
            mode,
        } => IbusEngineDbus::update_preedit_text(emitter, text, cursor_pos, visible, mode).await,
        OutboundSignal::HidePreeditText => IbusEngineDbus::hide_preedit_text(emitter).await,
        OutboundSignal::UpdateAuxiliaryText { text, visible } => {
            IbusEngineDbus::update_auxiliary_text(emitter, text, visible).await
        }
        OutboundSignal::HideAuxiliaryText => IbusEngineDbus::hide_auxiliary_text(emitter).await,
        OutboundSignal::UpdateLookupTable { table, visible } => {
            IbusEngineDbus::update_lookup_table(emitter, table, visible).await
        }
        OutboundSignal::HideLookupTable => IbusEngineDbus::hide_lookup_table(emitter).await,
        OutboundSignal::DeleteSurroundingText { offset, nchars } => {
            IbusEngineDbus::delete_surrounding_text(emitter, offset, nchars).await
        }
        OutboundSignal::RequireSurroundingText => {
            IbusEngineDbus::require_surrounding_text(emitter).await
        }
        OutboundSignal::RegisterProperties(props) => {
            IbusEngineDbus::register_properties(emitter, props).await
        }
        OutboundSignal::UpdateProperty(prop) => {
            IbusEngineDbus::update_property(emitter, prop).await
        }
    };
}

/// Calls `org.freedesktop.IBus.RegisterComponent` on the IBus daemon.
pub async fn register_component(conn: &Connection, exec_path: &str) -> zbus::Result<()> {
    let component = ibus_component_variant(exec_path, env!("CARGO_PKG_VERSION"));
    conn.call_method(
        Some(IBUS_SERVICE_IBUS),
        IBUS_PATH_IBUS,
        Some(IBUS_SERVICE_IBUS),
        "RegisterComponent",
        &(component,),
    )
    .await?;
    Ok(())
}

/// Connects to the configured IBus D-Bus address, exports the factory, acquires
/// `options.bus_name`, and serves until `shutdown_rx` triggers or `Factory.Destroy` arrives.
pub async fn serve_ibus_engine(
    hub: Arc<EngineHub>,
    options: ServeOptions,
    mut shutdown_rx: watch::Receiver<bool>,
) -> zbus::Result<()> {
    let (internal_shutdown_tx, mut internal_shutdown_rx) = watch::channel(false);

    let conn = zbus::connection::Builder::address(options.address.as_str())?
        .build()
        .await?;

    let factory = IbusFactoryService {
        hub: Arc::clone(&hub),
        conn: conn.clone(),
    };
    let factory_lifecycle = IbusFactoryLifecycle {
        shutdown_tx: internal_shutdown_tx,
    };

    conn.object_server().at(IBUS_FACTORY_PATH, factory).await?;
    conn.object_server()
        .at(IBUS_FACTORY_PATH, factory_lifecycle)
        .await?;

    if options.register_component {
        register_component(&conn, &options.exec_path).await?;
    } else {
        conn.request_name(options.bus_name.as_str()).await?;
    }

    tokio::select! {
        _ = shutdown_rx.changed() => {}
        _ = internal_shutdown_rx.changed() => {}
        _ = conn.closed() => {}
    }

    hub.flush_learning_now();
    Ok(())
}
