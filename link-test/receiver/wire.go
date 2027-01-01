// SPDX-License-Identifier: BSD-3-Clause
package main

import (
	"bufio"
	"context"
	"crypto/subtle"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"time"
)

const maxBytes uint32 = 64 << 20
const maxMs uint32 = 5000
const chunk = 16 << 10
const tokenLen = 24
const (
	okByte  = byte('Y')
	refused = byte('N')
	ack     = byte('A')
	done    = byte('D')
)

var errWire = errors.New("invalid or incomplete test")
var errAuth = errors.New("pairing refused")

type limits struct{ size, ms uint32 }

func (l limits) valid() bool { return l.size > 0 && l.size <= maxBytes && l.ms > 0 && l.ms <= maxMs }

type receipt struct{ bytes, nanos uint64 }

func (s receipt) valid(l limits) bool {
	return s.bytes > 0 && s.bytes <= uint64(l.size) && s.nanos > 0 && s.nanos <= uint64((time.Duration(l.ms)*time.Millisecond+settle).Nanoseconds())
}

// Stop scheduling data at the time budget. Only an already started frame and acknowledgements can use this window.
const settle = 1500 * time.Millisecond

func writeAll(w io.Writer, p []byte) error {
	for len(p) > 0 {
		n, e := w.Write(p)
		if e != nil {
			return e
		}
		if n == 0 {
			return io.ErrNoProgress
		}
		p = p[n:]
	}
	return nil
}
func sendFrames(w io.Writer, l limits) (uint64, error) {
	var block [chunk + 2]byte
	var sent uint64
	start := time.Now()
	stop := start.Add(time.Duration(l.ms) * time.Millisecond)
	for sent < uint64(l.size) && time.Now().Before(stop) {
		n := min(uint64(chunk), uint64(l.size)-sent)
		binary.BigEndian.PutUint16(block[:2], uint16(n))
		if e := writeAll(w, block[:2+n]); e != nil {
			return 0, e
		}
		sent += n
	}
	if e := writeAll(w, []byte{0, 0}); e != nil {
		return 0, e
	}
	return sent, nil
}

func readFrames(r io.Reader, l limits) (receipt, error) {
	var buf [chunk]byte
	var header [2]byte
	var count uint64
	start := time.Now()
	var last time.Duration
	for {
		if _, e := io.ReadFull(r, header[:]); e != nil {
			return receipt{}, e
		}
		n := uint64(binary.BigEndian.Uint16(header[:]))
		if n == 0 {
			v := receipt{count, uint64(last.Nanoseconds())}
			if !v.valid(l) {
				return receipt{}, errWire
			}
			return v, nil
		}
		if n > chunk || n > uint64(l.size)-count {
			return receipt{}, errWire
		}
		if _, e := io.ReadFull(r, buf[:n]); e != nil {
			return receipt{}, e
		}
		count += n
		last = time.Since(start)
	}
}
func encodeReceipt(w io.Writer, s receipt) error {
	var b [17]byte
	b[0] = ack
	binary.BigEndian.PutUint64(b[1:9], s.bytes)
	binary.BigEndian.PutUint64(b[9:], s.nanos)
	return writeAll(w, b[:])
}
func readReceipt(r io.Reader, l limits, n uint64) (receipt, error) {
	var b [17]byte
	if _, e := io.ReadFull(r, b[:]); e != nil {
		return receipt{}, e
	}
	s := receipt{binary.BigEndian.Uint64(b[1:9]), binary.BigEndian.Uint64(b[9:])}
	if b[0] != ack || !s.valid(l) || s.bytes != n {
		return receipt{}, errWire
	}
	return s, nil
}

func guardSame(ctx context.Context, g guard, want identity) error {
	got, e := g(ctx)
	if e != nil || got != want {
		return errRoute
	}
	return nil
}

// A valid token consumes the only session even if selection, transfer or acknowledgement subsequently fails.
func exchange(ctx context.Context, c net.Conn, token [tokenLen]byte, cap limits, g guard, id identity) (used bool, e error) {
	_ = c.SetDeadline(time.Now().Add(3 * time.Second))
	r := bufio.NewReaderSize(c, chunk+2)
	var h [4 + tokenLen + 8]byte
	if _, e = io.ReadFull(r, h[:]); e != nil {
		return false, e
	}
	if string(h[:4]) != "MSL1" || subtle.ConstantTimeCompare(h[4:4+tokenLen], token[:]) != 1 {
		_ = writeAll(c, []byte{refused})
		return false, errAuth
	}
	asked := limits{binary.BigEndian.Uint32(h[4+tokenLen:]), binary.BigEndian.Uint32(h[8+tokenLen:])}
	if !asked.valid() || !cap.valid() {
		_ = writeAll(c, []byte{refused})
		return true, errWire
	}
	l := limits{min(asked.size, cap.size), min(asked.ms, cap.ms)}
	if e = guardSame(ctx, g, id); e != nil {
		_ = writeAll(c, []byte{refused})
		return true, e
	}
	ctx, stop := context.WithCancel(ctx)
	defer stop()
	finished := make(chan struct{})
	defer close(finished)
	go func() {
		tick := time.NewTicker(500 * time.Millisecond)
		defer tick.Stop()
		for {
			select {
			case <-finished:
				return
			case <-ctx.Done():
				_ = c.Close()
				return
			case <-tick.C:
				if guardSame(ctx, g, id) != nil {
					_ = c.Close()
					return
				}
			}
		}
	}()
	var yes [9]byte
	yes[0] = okByte
	binary.BigEndian.PutUint32(yes[1:5], l.size)
	binary.BigEndian.PutUint32(yes[5:], l.ms)
	if e = writeAll(c, yes[:]); e != nil {
		return true, e
	}
	phase := time.Duration(l.ms)*time.Millisecond + settle
	_ = c.SetDeadline(time.Now().Add(phase))
	up, e := readFrames(r, l)
	if e != nil {
		return true, e
	}
	// The next direction only starts after an explicit ready signal, so neither side's guard timing is counted as bandwidth.
	if e = guardSame(ctx, g, id); e != nil {
		return true, e
	}
	_ = c.SetDeadline(time.Now().Add(3 * time.Second))
	if e = encodeReceipt(c, up); e != nil {
		return true, e
	}
	ready, e := r.ReadByte()
	if e != nil || ready != 'R' {
		return true, errWire
	}
	_ = c.SetDeadline(time.Now().Add(phase))
	down, e := sendFrames(c, l)
	if e != nil {
		return true, e
	}
	_ = c.SetDeadline(time.Now().Add(3 * time.Second))
	if _, e = readReceipt(r, l, down); e != nil {
		return true, e
	}
	if e = guardSame(ctx, g, id); e != nil {
		return true, e
	}
	return true, writeAll(c, []byte{done})
}
