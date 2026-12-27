package main

import (
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"testing"
	"time"
)

func testPeer(t *testing.T, name string, retryFor time.Duration, h http.HandlerFunc) *peer {
	t.Helper()
	srv := httptest.NewServer(h)
	t.Cleanup(srv.Close)
	u, _ := url.Parse(srv.URL)
	return newPeer(name, u.Hostname(), u.Port(), retryFor)
}

func expect(t *testing.T, ch chan string, want string) {
	t.Helper()
	select {
	case got := <-ch:
		if got != want {
			t.Fatalf("got %q, want %q", got, want)
		}
	case <-time.After(3 * time.Second):
		t.Fatalf("timed out waiting for %q", want)
	}
}

func TestBroadcastSkipsOrigin(t *testing.T) {
	got := make(chan string, 10)
	rec := func(name string) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			b, _ := io.ReadAll(r.Body)
			got <- name + ":" + string(b)
		}
	}
	peers = []*peer{testPeer(t, "mac", 0, rec("mac")), testPeer(t, "android", 0, rec("android"))}
	defer func() { peers = nil }()

	broadcast("android", "text/plain", []byte("a"))
	expect(t, got, "mac:a")
	broadcast("mac", "text/plain", []byte("b"))
	expect(t, got, "android:b")
	time.Sleep(100 * time.Millisecond)
	if len(got) != 0 {
		t.Fatalf("sent back to origin: %s", <-got)
	}
}

func TestRetriesUntilReachable(t *testing.T) {
	retryInterval = 20 * time.Millisecond
	got := make(chan string, 10)
	n := 0
	p := testPeer(t, "android", time.Minute, func(w http.ResponseWriter, r *http.Request) {
		n++
		if n < 3 {
			w.WriteHeader(http.StatusServiceUnavailable)
			return
		}
		b, _ := io.ReadAll(r.Body)
		got <- string(b)
	})
	p.set(&clip{"text/plain", []byte("x"), time.Now()})
	expect(t, got, "x")
}
