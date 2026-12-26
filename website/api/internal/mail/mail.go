// Package mail sends the sign-in message.
package mail

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"log/slog"
	"mime"
	"net"
	netmail "net/mail"
	"net/smtp"
	"strings"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
)

// SignIn is one sign-in message.
type SignIn struct {
	To, Locale, Link, Code string
}

// Sender delivers sign-in messages.
type Sender interface {
	Send(ctx context.Context, message SignIn) error
}

// New picks SMTP when configured, and in development prints the message instead.
func New(cfg *config.Config) Sender {
	if cfg.SMTP.Host != "" && cfg.SMTP.From != "" {
		return &smtpSender{cfg: cfg.SMTP}
	}
	if cfg.Dev {
		return logSender{}
	}
	return nil
}

// logSender is reachable only with a loopback http origin.
type logSender struct{}

func (logSender) Send(_ context.Context, m SignIn) error {
	slog.Warn("development sign-in message (no SMTP configured)", "code", m.Code, "link", m.Link)
	return nil
}

func compose(from string, m SignIn) (subject, body string) {
	subject = "Your Akshar sign-in code"
	body = fmt.Sprintf("Sign in to Akshar\n\nCode: %s\n\nOr open this link and press the button:\n%s\n\n"+
		"Both work once and expire in 10 minutes. If you did not ask for this, ignore this message.\n", m.Code, m.Link)
	if m.Locale == "ne" {
		subject = "तपाईंको अक्षर साइन-इन कोड"
		body = fmt.Sprintf("अक्षरमा साइन इन गर्नुहोस्\n\nकोड: %s\n\nवा यो लिङ्क खोलेर बटन थिच्नुहोस्:\n%s\n\n"+
			"दुवै एक पटक मात्र चल्छन् र १० मिनेटमा समाप्त हुन्छन्। तपाईंले नमागेको भए यो सन्देश बेवास्ता गर्नुहोस्।\n", m.Code, m.Link)
	}
	return subject, body
}

type smtpSender struct{ cfg config.SMTP }

func (s *smtpSender) Send(ctx context.Context, m SignIn) error {
	from, err := netmail.ParseAddress(s.cfg.From)
	if err != nil {
		return errors.New("AKSHAR_SMTP_FROM is not an address")
	}
	to, err := netmail.ParseAddress(m.To)
	if err != nil {
		return errors.New("recipient is not an address")
	}
	subject, body := compose(s.cfg.From, m)
	message := strings.Join([]string{
		"From: " + from.String(),
		"To: " + to.Address,
		"Subject: " + mime.BEncoding.Encode("utf-8", subject),
		"Date: " + time.Now().UTC().Format(time.RFC1123Z),
		"MIME-Version: 1.0",
		"Content-Type: text/plain; charset=utf-8",
		"Content-Transfer-Encoding: 8bit",
		"Auto-Submitted: auto-generated",
		"", strings.ReplaceAll(body, "\n", "\r\n"),
	}, "\r\n")

	deadline, ok := ctx.Deadline()
	if !ok {
		deadline = time.Now().Add(20 * time.Second)
	}
	dialer := net.Dialer{Deadline: deadline}
	address := net.JoinHostPort(s.cfg.Host, s.cfg.Port)
	tlsConfig := &tls.Config{ServerName: s.cfg.Host, MinVersion: tls.VersionTLS12}
	var conn net.Conn
	if s.cfg.Port == "465" {
		conn, err = tls.DialWithDialer(&dialer, "tcp", address, tlsConfig)
	} else {
		conn, err = dialer.DialContext(ctx, "tcp", address)
	}
	if err != nil {
		return err
	}
	_ = conn.SetDeadline(deadline)
	client, err := smtp.NewClient(conn, s.cfg.Host)
	if err != nil {
		conn.Close()
		return err
	}
	defer client.Close()
	if s.cfg.Port != "465" {
		if ok, _ := client.Extension("STARTTLS"); ok {
			if err := client.StartTLS(tlsConfig); err != nil {
				return err
			}
		} else if ip := net.ParseIP(s.cfg.Host); s.cfg.Host != "localhost" && (ip == nil || !ip.IsLoopback()) {
			// The message holds a sign-in link: never send it in clear over a network.
			return errors.New("SMTP server offers no STARTTLS")
		}
	}
	if s.cfg.Username != "" {
		if err := client.Auth(smtp.PlainAuth("", s.cfg.Username, s.cfg.Password, s.cfg.Host)); err != nil {
			return err
		}
	}
	if err := client.Mail(from.Address); err != nil {
		return err
	}
	if err := client.Rcpt(to.Address); err != nil {
		return err
	}
	w, err := client.Data()
	if err != nil {
		return err
	}
	if _, err := w.Write([]byte(message)); err != nil {
		return err
	}
	if err := w.Close(); err != nil {
		return err
	}
	return client.Quit()
}
