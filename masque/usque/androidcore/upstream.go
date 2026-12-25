package main

import (
	"context"
	"errors"
	"net"
	"net/http"
	"net/netip"
	"time"

	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun/netstack"
)

type warpInterface struct{ tun.Device }

// The private IP stack's only route is WARP. Never dial the physical network
// here, even if a DNS lookup or a TCP handshake times out.
func (d *countingDevice) startUpstream(ctx context.Context, cfg Config, mtu int) error {
	if len(cfg.UpstreamToken) < 32 || len(cfg.Addresses) == 0 {
		return errors.New("missing WARP upstream settings")
	}
	var ips []netip.Addr
	for _, s := range cfg.Addresses {
		ip, err := netip.ParseAddr(s)
		if err != nil {
			return err
		}
		ips = append(ips, ip)
	}
	nic, stack, err := netstack.CreateNetTUN(ips, []netip.Addr{netip.MustParseAddr("1.1.1.1"), netip.MustParseAddr("1.0.0.1")}, mtu)
	if err != nil {
		return err
	}
	d.upstream = &warpInterface{nic}
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return err
	}
	server := &http.Server{
		Handler:           warpConnect(cfg.UpstreamToken, stack.DialContext),
		ReadHeaderTimeout: 5 * time.Second, IdleTimeout: 10 * time.Second, MaxHeaderBytes: 16384,
	}
	go func() { <-ctx.Done(); server.Close() }()
	go func() {
		if err := server.Serve(listener); err != nil && !errors.Is(err, http.ErrServerClosed) {
			fatal(err)
		}
	}()
	emit(event{Event: "upstream", Port: listener.Addr().(*net.TCPAddr).Port})
	return nil
}
