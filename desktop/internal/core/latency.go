package core

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"os/exec"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"time"
)

type LatencyResult struct {
	OK       bool   `json:"ok"`
	DelayMs  int    `json:"delayMs"`
	ViaProxy bool   `json:"viaProxy"`
	Reason   string `json:"reason,omitempty"`
}

var pingTimeRe = regexp.MustCompile(`(?i)(?:time|时间)[=<]\s*([0-9.]+)\s*ms`)

func MeasureNodeLatency(ctx context.Context, node ProxyNode, isActiveConnected bool, mixedPort int) LatencyResult {
	if isActiveConnected {
		return measureViaProxy(ctx, mixedPort)
	}
	return measureDirectServer(ctx, node.ServerHost, node.ServerPort, node.Protocol.IsUDPBased())
}

func measureViaProxy(ctx context.Context, mixedPort int) LatencyResult {
	transport := &http.Transport{
		DisableKeepAlives: true,
	}
	if mixedPort > 0 {
		proxyURL, _ := url.Parse(fmt.Sprintf("http://127.0.0.1:%d", mixedPort))
		transport.Proxy = http.ProxyURL(proxyURL)
	}
	client := &http.Client{
		Transport: transport,
		Timeout:   3500 * time.Millisecond,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}

	urls := []string{
		"https://www.gstatic.com/generate_204",
		"http://cp.cloudflare.com/generate_204",
	}
	lastErr := "超时"
	for _, u := range urls {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
		if err != nil {
			continue
		}
		start := time.Now()
		resp, err := client.Do(req)
		if err != nil {
			lastErr = "超时"
			continue
		}
		_ = resp.Body.Close()
		ms := int(time.Since(start).Milliseconds())
		if ms < 1 {
			ms = 1
		}
		if resp.StatusCode >= 200 && resp.StatusCode < 400 {
			return LatencyResult{OK: true, DelayMs: ms, ViaProxy: true}
		}
		lastErr = fmt.Sprintf("异常(%d)", resp.StatusCode)
	}
	return LatencyResult{OK: false, Reason: lastErr}
}

func measureDirectServer(ctx context.Context, host string, port int, preferICMP bool) LatencyResult {
	cleanHost := strings.TrimSuffix(strings.TrimPrefix(strings.TrimSpace(host), "["), "]")
	ips, err := net.DefaultResolver.LookupIPAddr(ctx, cleanHost)
	if err != nil || len(ips) == 0 {
		return LatencyResult{OK: false, Reason: "解析失败"}
	}
	resolvedIP := ips[0].IP.String()
	for _, ip := range ips {
		if ip.IP.To4() != nil {
			resolvedIP = ip.IP.String()
			break
		}
	}

	if !preferICMP && port >= 1 && port <= 65535 {
		if ms, ok := tcpPing(ctx, resolvedIP, port); ok {
			return LatencyResult{OK: true, DelayMs: ms}
		}
	}

	if ms, ok := systemPing(ctx, resolvedIP); ok {
		return LatencyResult{OK: true, DelayMs: ms}
	}

	probePorts := []int{443, 80, 22}
	if preferICMP && port >= 1 && port <= 65535 {
		probePorts = append([]int{port}, probePorts...)
	}
	for _, p := range probePorts {
		if ms, ok := tcpPing(ctx, resolvedIP, p); ok {
			return LatencyResult{OK: true, DelayMs: ms}
		}
	}
	return LatencyResult{OK: false, Reason: "超时"}
}

func tcpPing(ctx context.Context, ip string, port int) (int, bool) {
	dialer := &net.Dialer{Timeout: 2500 * time.Millisecond}
	addr := net.JoinHostPort(ip, strconv.Itoa(port))
	start := time.Now()
	conn, err := dialer.DialContext(ctx, "tcp", addr)
	if err != nil {
		return 0, false
	}
	_ = conn.Close()
	ms := int(time.Since(start).Milliseconds())
	if ms < 1 {
		ms = 1
	}
	return ms, true
}

func systemPing(ctx context.Context, ip string) (int, bool) {
	pingCtx, cancel := context.WithTimeout(ctx, 2500*time.Millisecond)
	defer cancel()

	var cmd *exec.Cmd
	if runtime.GOOS == "windows" {
		cmd = exec.CommandContext(pingCtx, "ping", "-n", "1", "-w", "2000", ip)
		hideCmdWindow(cmd)
	} else {
		cmd = exec.CommandContext(pingCtx, "ping", "-c", "1", "-W", "2", ip)
	}
	out, err := cmd.CombinedOutput()
	if err != nil {
		return 0, false
	}
	m := pingTimeRe.FindStringSubmatch(string(out))
	if len(m) < 2 {
		return 0, false
	}
	f, err := strconv.ParseFloat(m[1], 64)
	if err != nil {
		return 0, false
	}
	ms := int(f)
	if ms < 1 {
		ms = 1
	}
	return ms, true
}
