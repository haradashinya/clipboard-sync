package main

import "testing"

func TestIsAllowedSource(t *testing.T) {
	for addr, want := range map[string]bool{
		"100.64.0.1:1234":            true,
		"100.127.255.254:1234":       true,
		"[::ffff:100.100.1.1]:1234":  true,
		"[fd7a:115c:a1e0::1]:1234":   true,
		"127.0.0.1:1234":             true,
		"[::1]:1234":                 true,
		"192.168.2.10:1234":          false,
		"[::ffff:192.168.2.10]:1234": false,
		"100.63.255.255:1234":        false,
		"100.128.0.1:1234":           false,
		"[2001:db8::1]:1234":         false,
		"[fe80::1%wlan0]:1234":       false,
		"":                           false,
	} {
		if got := isAllowedSource(addr); got != want {
			t.Errorf("isAllowedSource(%q) = %v, want %v", addr, got, want)
		}
	}
}
