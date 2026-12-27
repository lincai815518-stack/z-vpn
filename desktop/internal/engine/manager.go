package engine

import (
	"bytes"
	"errors"
	"fmt"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"github.com/lincai815518-stack/z-vpn/desktop/internal/core"
	"github.com/lincai815518-stack/z-vpn/desktop/internal/platform"
)

type Status string

const (
	StatusDisconnected  Status = "disconnected"
	StatusConnecting    Status = "connecting"
	StatusConnected     Status = "connected"
	StatusSwitching     Status = "switching"
	StatusDisconnecting Status = "disconnecting"
)

type EngineState struct {
	Status           Status         `json:"status"`
	ConnectedSinceMs int64          `json:"connectedSinceMs"`
	ActiveMode       core.ProxyMode `json:"activeMode"`
	ActiveRunMode    core.RunMode   `json:"activeRunMode"`
	ActiveNodeID     string         `json:"activeNodeId"`
	ActiveNodeName   string         `json:"activeNodeName"`
	MixedPort        int            `json:"mixedPort"`
	SwitchingMessage string         `json:"switchingMessage,omitempty"`
	LastError        string         `json:"lastError,omitempty"`
	NeedsAdminForTun bool           `json:"needsAdminForTun"`
	IsAdmin          bool           `json:"isAdmin"`
}

type Paths struct {
	SingBoxBin    string
	GeositeCNPath string
	GeoipCNPath   string
	DataDir       string
}

type Manager struct {
	mu           sync.Mutex
	store        *core.Store
	paths        Paths
	state        EngineState
	cmd          *exec.Cmd
	stderrBuf    *bytes.Buffer
	proxyEnabled bool
}

func NewManager(store *core.Store, paths Paths) *Manager {
	snap := store.Snapshot()
	return &Manager{
		store: store,
		paths: paths,
		state: EngineState{
			Status:        StatusDisconnected,
			ActiveMode:    snap.ProxyMode,
			ActiveRunMode: snap.RunMode,
			IsAdmin:       platform.IsAdmin(),
		},
	}
}

func (m *Manager) State() EngineState {
	m.mu.Lock()
	defer m.mu.Unlock()
	st := m.state
	st.IsAdmin = platform.IsAdmin()
	return st
}

func (m *Manager) ClearError() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.state.LastError = ""
	m.state.NeedsAdminForTun = false
}

func (m *Manager) IsRunning() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.state.Status == StatusConnected || m.state.Status == StatusConnecting || m.state.Status == StatusSwitching
}

func (m *Manager) Start() error {
	return m.startOrReload(false, "")
}

func (m *Manager) Reload(switchMessage string) error {
	return m.startOrReload(true, switchMessage)
}

func (m *Manager) startOrReload(isReload bool, switchMessage string) error {
	m.mu.Lock()
	defer m.mu.Unlock()

	snap := m.store.Snapshot()
	selected := snap.SelectedNode()
	if selected == nil {
		err := errors.New("请先添加至少一个节点配置")
		m.state.LastError = err.Error()
		return err
	}

	if snap.RunMode == core.RunModeTun && !platform.IsAdmin() {
		err := errors.New("开启 TUN 虚拟网卡模式需要管理员权限，请点击下方按钮以管理员身份重启")
		m.state.LastError = err.Error()
		m.state.NeedsAdminForTun = true
		return err
	}

	parsed, err := core.ParseNode(selected.RawContent, selected.Protocol == core.ProtocolWireGuard)
	if err != nil {
		m.state.LastError = err.Error()
		return err
	}

	if _, err := os.Stat(m.paths.SingBoxBin); err != nil {
		errMsg := fmt.Sprintf("未找到核心组件 sing-box.exe（%s）", m.paths.SingBoxBin)
		m.state.LastError = errMsg
		return errors.New(errMsg)
	}

	prevSince := m.state.ConnectedSinceMs
	if isReload {
		m.state.Status = StatusSwitching
		if switchMessage != "" {
			m.state.SwitchingMessage = switchMessage
		} else {
			m.state.SwitchingMessage = fmt.Sprintf("正在切换至 %s...", selected.Name)
		}
	} else {
		m.state.Status = StatusConnecting
		m.state.SwitchingMessage = ""
	}
	m.state.LastError = ""
	m.state.NeedsAdminForTun = false
	m.state.ActiveMode = snap.ProxyMode
	m.state.ActiveRunMode = snap.RunMode
	m.state.ActiveNodeID = selected.ID
	m.state.ActiveNodeName = selected.Name

	// Stop previous sing-box process cleanly before launching the new one
	m.stopProcessLocked()

	mixedPort := pickMixedPort(7890)
	configJSON, err := core.BuildSingBoxConfig(core.SingBoxBuildOptions{
		Node:          parsed,
		Mode:          snap.ProxyMode,
		RunMode:       snap.RunMode,
		MixedPort:     mixedPort,
		GeositeCNPath: m.paths.GeositeCNPath,
		GeoipCNPath:   m.paths.GeoipCNPath,
	})
	if err != nil {
		m.setFailedLocked("生成配置失败：" + err.Error())
		return err
	}

	configPath := filepath.Join(m.paths.DataDir, "sing-box-active.json")
	if err := os.WriteFile(configPath, []byte(configJSON), 0o600); err != nil {
		m.setFailedLocked("写入运行配置失败：" + err.Error())
		return err
	}

	cmd := exec.Command(m.paths.SingBoxBin, "run", "-c", configPath)
	cmd.Dir = filepath.Dir(m.paths.SingBoxBin)
	platform.ConfigureHiddenProcess(cmd)

	var stderr bytes.Buffer
	cmd.Stderr = &stderr
	cmd.Stdout = &stderr

	if err := cmd.Start(); err != nil {
		m.setFailedLocked("启动 sing-box 失败：" + err.Error())
		return err
	}
	platform.AttachKillOnCloseJob(cmd.Process.Pid)

	m.cmd = cmd
	m.stderrBuf = &stderr

	// Monitor unexpected early exit
	exited := make(chan error, 1)
	go func(c *exec.Cmd) {
		exited <- c.Wait()
	}(cmd)

	// Wait until local mixed port is ready (or sing-box exits with an error)
	if err := waitPortReady(mixedPort, 4*time.Second, exited); err != nil {
		errText := strings.TrimSpace(stderr.String())
		m.stopProcessLocked()
		msg := friendlyStartError(errText, err)
		m.setFailedLocked(msg)
		return errors.New(msg)
	}

	// Apply or clear Windows system proxy depending on RunMode
	if snap.RunMode == core.RunModeSystemProxy {
		if err := platform.EnableSystemProxy("127.0.0.1", mixedPort); err != nil {
			m.stopProcessLocked()
			m.setFailedLocked(err.Error())
			return err
		}
		m.proxyEnabled = true
	} else if m.proxyEnabled {
		_ = platform.DisableSystemProxy()
		m.proxyEnabled = false
	}

	since := time.Now().UnixMilli()
	if isReload && prevSince > 0 {
		since = prevSince
	}
	m.state.Status = StatusConnected
	m.state.ConnectedSinceMs = since
	m.state.MixedPort = mixedPort
	m.state.SwitchingMessage = ""
	m.state.LastError = ""

	// Background watcher: if sing-box crashes later while connected, clean up system proxy & update state
	go m.watchProcess(cmd, &stderr, exited)

	return nil
}

func (m *Manager) watchProcess(cmd *exec.Cmd, stderr *bytes.Buffer, exited <-chan error) {
	err := <-exited
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.cmd != cmd {
		return // Intentionally replaced or stopped
	}
	m.cmd = nil
	if m.proxyEnabled {
		_ = platform.DisableSystemProxy()
		m.proxyEnabled = false
	}
	m.state.Status = StatusDisconnected
	m.state.ConnectedSinceMs = 0
	m.state.MixedPort = 0
	m.state.SwitchingMessage = ""
	if err != nil {
		m.state.LastError = friendlyStartError(strings.TrimSpace(stderr.String()), err)
	}
}

func (m *Manager) Stop() {
	m.mu.Lock()
	defer m.mu.Unlock()

	m.state.Status = StatusDisconnecting
	m.state.SwitchingMessage = ""

	if m.proxyEnabled {
		_ = platform.DisableSystemProxy()
		m.proxyEnabled = false
	} else {
		// Defensive cleanup on explicit disconnect
		_ = platform.DisableSystemProxy()
	}

	m.stopProcessLocked()

	m.state.Status = StatusDisconnected
	m.state.ConnectedSinceMs = 0
	m.state.ActiveNodeID = ""
	m.state.MixedPort = 0
	m.state.SwitchingMessage = ""
}

func (m *Manager) RefreshActiveNodeName(name string) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.state.Status == StatusConnected || m.state.Status == StatusSwitching {
		m.state.ActiveNodeName = name
	}
}

func (m *Manager) stopProcessLocked() {
	if m.cmd != nil && m.cmd.Process != nil {
		_ = m.cmd.Process.Kill()
		_, _ = m.cmd.Process.Wait()
	}
	m.cmd = nil
	m.stderrBuf = nil
}

func (m *Manager) setFailedLocked(msg string) {
	if m.proxyEnabled {
		_ = platform.DisableSystemProxy()
		m.proxyEnabled = false
	}
	m.state.Status = StatusDisconnected
	m.state.ConnectedSinceMs = 0
	m.state.MixedPort = 0
	m.state.SwitchingMessage = ""
	m.state.LastError = msg
}

func pickMixedPort(preferred int) int {
	if ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", preferred)); err == nil {
		_ = ln.Close()
		return preferred
	}
	if ln, err := net.Listen("tcp", "127.0.0.1:0"); err == nil {
		port := ln.Addr().(*net.TCPAddr).Port
		_ = ln.Close()
		return port
	}
	return preferred
}

func waitPortReady(port int, timeout time.Duration, exited <-chan error) error {
	deadline := time.Now().Add(timeout)
	addr := fmt.Sprintf("127.0.0.1:%d", port)
	for time.Now().Before(deadline) {
		select {
		case err := <-exited:
			if err != nil {
				return err
			}
			return errors.New("核心进程意外退出")
		default:
		}
		conn, err := net.DialTimeout("tcp", addr, 150*time.Millisecond)
		if err == nil {
			_ = conn.Close()
			return nil
		}
		time.Sleep(120 * time.Millisecond)
	}
	return errors.New("核心启动超时")
}

func friendlyStartError(stderr string, err error) string {
	lower := strings.ToLower(stderr)
	switch {
	case strings.Contains(lower, "access is denied") || strings.Contains(lower, "wintun"):
		return "TUN 虚拟网卡创建失败，请以管理员身份运行 Z.exe"
	case strings.Contains(lower, "wireguard"):
		return "WireGuard 参数有误，请检查配置文件"
	case stderr != "":
		lines := strings.Split(stderr, "\n")
		last := strings.TrimSpace(lines[len(lines)-1])
		if len(last) > 160 {
			last = last[:160] + "..."
		}
		return "启动失败：" + last
	default:
		return "启动失败：" + err.Error()
	}
}
