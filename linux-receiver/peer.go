package main

import (
	"bytes"
	"fmt"
	"log"
	"net/http"
	"sync"
	"time"
)

// originHeader はどの端末でコピーされた内容かを表す。送信元へ送り返さないために使う。
const originHeader = "X-Clipboard-Origin"

var retryInterval = 3 * time.Second

type clip struct {
	contentType string
	data        []byte
	at          time.Time
}

// peer は送信先の端末。未送信の内容は最新の 1 件だけを持つ。
type peer struct {
	name     string
	endpoint string
	retryFor time.Duration // 0 なら再送しない
	client   *http.Client
	wake     chan struct{}

	mu      sync.Mutex
	pending *clip
}

var peers []*peer

func newPeer(name, host, port string, retryFor time.Duration) *peer {
	p := &peer{
		name:     name,
		endpoint: fmt.Sprintf("http://%s:%s/clipboard", host, port),
		retryFor: retryFor,
		client:   &http.Client{Timeout: 20 * time.Second},
		wake:     make(chan struct{}, 1),
	}
	log.Printf("sending to %s enabled. target=%s", name, p.endpoint)
	go p.run()
	return p
}

// broadcast は送信元以外のすべての端末に送る。
func broadcast(origin, contentType string, data []byte) {
	for _, p := range peers {
		if p.name == origin {
			p.set(nil) // 相手のほうが新しいので、未送信の古い内容は捨てる
			continue
		}
		p.set(&clip{contentType, data, time.Now()})
	}
}

func (p *peer) set(c *clip) {
	p.mu.Lock()
	p.pending = c
	p.mu.Unlock()
	select {
	case p.wake <- struct{}{}:
	default:
	}
}

func (p *peer) current() *clip {
	p.mu.Lock()
	defer p.mu.Unlock()
	return p.pending
}

func (p *peer) done(c *clip) {
	p.mu.Lock()
	defer p.mu.Unlock()
	if p.pending == c {
		p.pending = nil
	}
}

func (p *peer) run() {
	for range p.wake {
		for c := p.current(); c != nil; c = p.current() {
			err := p.send(c)
			if err == nil {
				log.Printf("forwarded clipboard to %s (%d bytes, %s)", p.name, len(c.data), c.contentType)
				p.done(c)
				continue
			}
			if time.Since(c.at) >= p.retryFor {
				log.Printf("forward to %s failed: %v", p.name, err)
				p.done(c)
				continue
			}
			// 新しい内容が来たら待たずに送る
			select {
			case <-p.wake:
			case <-time.After(retryInterval):
			}
		}
	}
}

func (p *peer) send(c *clip) error {
	req, err := http.NewRequest(http.MethodPost, p.endpoint, bytes.NewReader(c.data))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", c.contentType)
	resp, err := p.client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("unexpected status: %d", resp.StatusCode)
	}
	return nil
}
