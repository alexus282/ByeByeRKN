package main

import (
	"context"
	"crypto/subtle"
	"encoding/base64"
	"io"
	"net"
	"net/http"
	"time"
)

// Loopback is shared with other apps on Android. A fresh credential is supplied
// over stdin for each process, never in argv or events.
func warpConnect(token string, dial func(context.Context, string, string) (net.Conn, error)) http.HandlerFunc {
	auth := "Basic " + base64.StdEncoding.EncodeToString([]byte("warp:"+token))
	return func(w http.ResponseWriter, r *http.Request) {
		if subtle.ConstantTimeCompare([]byte(r.Header.Get("Proxy-Authorization")), []byte(auth)) != 1 {
			w.Header().Set("Proxy-Authenticate", `Basic realm="warp"`)
			w.WriteHeader(http.StatusProxyAuthRequired)
			return
		}
		if r.Method != http.MethodConnect {
			w.WriteHeader(http.StatusMethodNotAllowed)
			return
		}
		if _, _, err := net.SplitHostPort(r.Host); err != nil {
			w.WriteHeader(http.StatusBadRequest)
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
		remote, err := dial(ctx, "tcp", r.Host)
		cancel()
		if err != nil {
			w.WriteHeader(http.StatusBadGateway)
			return
		}
		defer remote.Close()
		local, rw, err := w.(http.Hijacker).Hijack()
		if err != nil {
			return
		}
		defer local.Close()
		if _, err := io.WriteString(local, "HTTP/1.1 200 Connection Established\r\n\r\n"); err != nil {
			return
		}
		go func() {
			io.Copy(remote, rw.Reader)
			if tcp, ok := remote.(interface{ CloseWrite() error }); ok {
				tcp.CloseWrite()
			} else {
				remote.Close()
			}
		}()
		io.Copy(local, remote)
	}
}
