package main

import (
	"bufio"
	"context"
	"encoding/base64"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"
)

func TestOnlyAuthenticatedConnectUsesWarp(t *testing.T) {
	handler := warpConnect("token", func(context.Context, string, string) (net.Conn, error) {
		t.Fatal("unexpected WARP dial")
		return nil, nil
	})
	for _, test := range []struct {
		method, token string
		want          int
	}{
		{"CONNECT", "", 407}, {"CONNECT", "wrong", 407}, {"GET", "token", 405},
	} {
		r := httptest.NewRequest(test.method, "example.org:443", nil)
		if test.token != "" {
			r.Header.Set("Proxy-Authorization", "Basic "+base64.StdEncoding.EncodeToString([]byte("warp:"+test.token)))
		}
		w := httptest.NewRecorder()
		handler.ServeHTTP(w, r)
		if w.Code != test.want {
			t.Fatalf("%s status %d, want %d", test.method, w.Code, test.want)
		}
	}
}

func TestWarpTunnelForwardsBufferedData(t *testing.T) {
	server := httptest.NewServer(warpConnect("token", func(_ context.Context, network, address string) (net.Conn, error) {
		if network != "tcp" || address != "example.org:443" {
			return nil, fmt.Errorf("unexpected dial")
		}
		peer, remote := net.Pipe()
		go func() {
			defer peer.Close()
			data := make([]byte, 4)
			if _, err := io.ReadFull(peer, data); err == nil {
				peer.Write(data)
			}
		}()
		return remote, nil
	}))
	defer server.Close()
	conn, err := net.DialTimeout("tcp", server.Listener.Addr().String(), time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(3 * time.Second))
	auth := base64.StdEncoding.EncodeToString([]byte("warp:token"))
	fmt.Fprintf(conn, "CONNECT example.org:443 HTTP/1.1\r\nHost: example.org:443\r\nProxy-Authorization: Basic %s\r\n\r\nping", auth)
	r := bufio.NewReader(conn)
	response, err := http.ReadResponse(r, &http.Request{Method: "CONNECT"})
	if err != nil {
		t.Fatal(err)
	}
	if response.StatusCode != 200 {
		t.Fatal(response.Status)
	}
	data := make([]byte, 4)
	if _, err := io.ReadFull(r, data); err != nil || string(data) != "ping" {
		t.Fatalf("invalid echo %q: %v", data, err)
	}
}
