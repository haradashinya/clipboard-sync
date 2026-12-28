package main

import (
	"log"
	"net/http"
	"net/netip"
)

// 受信に認証は無いので、Tailscale の端末（と自分自身）からの接続だけを受け付ける。
var allowedSources = []netip.Prefix{
	netip.MustParsePrefix("100.64.0.0/10"),       // Tailscale IPv4
	netip.MustParsePrefix("fd7a:115c:a1e0::/48"), // Tailscale IPv6
	netip.MustParsePrefix("127.0.0.0/8"),
	netip.MustParsePrefix("::1/128"),
}

func isAllowedSource(remoteAddr string) bool {
	ap, err := netip.ParseAddrPort(remoteAddr)
	if err != nil {
		return false
	}
	addr := ap.Addr().Unmap()
	for _, p := range allowedSources {
		if p.Contains(addr) {
			return true
		}
	}
	return false
}

func tailscaleOnly(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !isAllowedSource(r.RemoteAddr) {
			log.Printf("rejected connection from %s", r.RemoteAddr)
			http.Error(w, "forbidden", http.StatusForbidden)
			return
		}
		next(w, r)
	}
}
