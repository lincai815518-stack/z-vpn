package ui

import (
	"context"
	"crypto/rand"
	"embed"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/lincai815518-stack/z-vpn/desktop/internal/core"
	"github.com/lincai815518-stack/z-vpn/desktop/internal/engine"
	"github.com/lincai815518-stack/z-vpn/desktop/internal/platform"
)

//go:embed web/index.html
var webFS embed.FS

type Server struct {
	store    *core.Store
	manager  *engine.Manager
	token    string
	listener net.Listener
	httpSrv  *http.Server
	onQuit   func()
}

func StartServer(store *core.Store, manager *engine.Manager, onQuit func()) (*Server, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	var tb [16]byte
	_, _ = rand.Read(tb[:])
	token := hex.EncodeToString(tb[:])

	s := &Server{
		store:    store,
		manager:  manager,
		token:    token,
		listener: ln,
		onQuit:   onQuit,
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/", s.handleIndex)
	mux.HandleFunc("/api/state", s.auth(s.handleState))
	mux.HandleFunc("/api/vpn/start", s.auth(s.handleVpnStart))
	mux.HandleFunc("/api/vpn/stop", s.auth(s.handleVpnStop))
	mux.HandleFunc("/api/mode", s.auth(s.handleProxyMode))
	mux.HandleFunc("/api/run-mode", s.auth(s.handleRunMode))
	mux.HandleFunc("/api/nodes/select", s.auth(s.handleSelectNode))
	mux.HandleFunc("/api/nodes/preview", s.auth(s.handlePreviewNode))
	mux.HandleFunc("/api/nodes/save", s.auth(s.handleSaveNode))
	mux.HandleFunc("/api/nodes/rename", s.auth(s.handleRenameNode))
	mux.HandleFunc("/api/nodes/delete", s.auth(s.handleDeleteNode))
	mux.HandleFunc("/api/latency/test", s.auth(s.handleLatencyTest))
	mux.HandleFunc("/api/error/clear", s.auth(s.handleClearError))
	mux.HandleFunc("/api/admin/relaunch", s.auth(s.handleRelaunchAdmin))

	s.httpSrv = &http.Server{Handler: mux}
	go func() {
		_ = s.httpSrv.Serve(ln)
	}()
	return s, nil
}

func (s *Server) URL() string {
	return fmt.Sprintf("http://%s/?token=%s", s.listener.Addr().String(), s.token)
}

func (s *Server) Close() {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	_ = s.httpSrv.Shutdown(ctx)
}

func (s *Server) auth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("X-Z-Token") != s.token {
			writeError(w, http.StatusForbidden, "invalid token")
			return
		}
		next(w, r)
	}
}

func (s *Server) handleIndex(w http.ResponseWriter, r *http.Request) {
	b, err := webFS.ReadFile("web/index.html")
	if err != nil {
		http.Error(w, "UI missing", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(b)
}

func (s *Server) writeFullState(w http.ResponseWriter) {
	writeJSON(w, http.StatusOK, map[string]any{
		"config": s.store.Snapshot(),
		"engine": s.manager.State(),
	})
}

func (s *Server) handleState(w http.ResponseWriter, _ *http.Request) {
	s.writeFullState(w)
}

func (s *Server) handleVpnStart(w http.ResponseWriter, _ *http.Request) {
	if err := s.manager.Start(); err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	s.writeFullState(w)
}

func (s *Server) handleVpnStop(w http.ResponseWriter, _ *http.Request) {
	s.manager.Stop()
	s.writeFullState(w)
}

func (s *Server) handleProxyMode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ProxyMode string `json:"proxyMode"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	mode := core.ParseProxyMode(req.ProxyMode)
	if err := s.store.SetProxyMode(mode); err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}
	if s.manager.IsRunning() {
		label := "智能分流"
		if mode == core.ProxyModeGlobal {
			label = "全局模式"
		}
		_ = s.manager.Reload("正在切换至 " + label + "...")
	}
	s.writeFullState(w)
}

func (s *Server) handleRunMode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		RunMode string `json:"runMode"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	runMode := core.ParseRunMode(req.RunMode)
	if err := s.store.SetRunMode(runMode); err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}
	if s.manager.IsRunning() {
		label := "系统代理"
		if runMode == core.RunModeTun {
			label = "TUN 虚拟网卡"
		}
		if err := s.manager.Reload("正在切换至 " + label + "..."); err != nil {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
	}
	s.writeFullState(w)
}

func (s *Server) handleSelectNode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	prevSelected := s.store.Snapshot().SelectedNodeID
	node, err := s.store.SelectNode(req.ID)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if s.manager.IsRunning() && prevSelected != node.ID {
		if err := s.manager.Reload("正在切换至 " + node.Name + "..."); err != nil {
			writeError(w, http.StatusBadRequest, err.Error())
			return
		}
	}
	s.writeFullState(w)
}

func (s *Server) handlePreviewNode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		RawContent  string `json:"rawContent"`
		IsWireGuard bool   `json:"isWireGuard"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	parsed, err := core.ParseNode(req.RawContent, req.IsWireGuard)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	var summary string
	if parsed.WireGuard != nil {
		summary = fmt.Sprintf("识别成功 · WireGuard · %s:%d · MTU %d", parsed.ServerHost, parsed.ServerPort, parsed.WireGuard.MTU)
	} else {
		summary = fmt.Sprintf("识别成功 · %s · %s:%d", parsed.Protocol.DisplayName(), parsed.ServerHost, parsed.ServerPort)
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"summary":       summary,
		"suggestedName": parsed.SuggestedName,
	})
}

func (s *Server) handleSaveNode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID          string `json:"id"`
		Name        string `json:"name"`
		RawContent  string `json:"rawContent"`
		IsWireGuard bool   `json:"isWireGuard"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}

	var saved core.ProxyNode
	var err error
	if strings.TrimSpace(req.ID) == "" {
		saved, err = s.store.AddNode(req.Name, req.RawContent, req.IsWireGuard)
	} else {
		saved, err = s.store.UpdateNode(req.ID, req.Name, req.RawContent, req.IsWireGuard)
	}
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	if req.ID != "" && s.manager.IsRunning() && s.store.Snapshot().SelectedNodeID == saved.ID {
		_ = s.manager.Reload("正在重载 " + saved.Name + "...")
	}
	s.writeFullState(w)
}

func (s *Server) handleRenameNode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID   string `json:"id"`
		Name string `json:"name"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	renamed, err := s.store.RenameNode(req.ID, req.Name)
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}
	if s.store.Snapshot().SelectedNodeID == renamed.ID {
		s.manager.RefreshActiveNodeName(renamed.Name)
	}
	s.writeFullState(w)
}

func (s *Server) handleDeleteNode(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	eng := s.manager.State()
	snap := s.store.Snapshot()
	if s.manager.IsRunning() && (eng.ActiveNodeID == req.ID || snap.SelectedNodeID == req.ID) {
		s.manager.Stop()
	}
	if err := s.store.DeleteNode(req.ID); err != nil {
		writeError(w, http.StatusInternalServerError, err.Error())
		return
	}
	s.writeFullState(w)
}

func (s *Server) handleLatencyTest(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeError(w, http.StatusBadRequest, "参数错误")
		return
	}
	snap := s.store.Snapshot()
	var target *core.ProxyNode
	for i := range snap.Nodes {
		if snap.Nodes[i].ID == req.ID {
			target = &snap.Nodes[i]
			break
		}
	}
	if target == nil {
		writeError(w, http.StatusNotFound, "未找到该节点")
		return
	}
	eng := s.manager.State()
	isActiveConnected := eng.Status == engine.StatusConnected &&
		(eng.ActiveNodeID == target.ID || snap.SelectedNodeID == target.ID)
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	res := core.MeasureNodeLatency(ctx, *target, isActiveConnected, eng.MixedPort)
	writeJSON(w, http.StatusOK, res)
}

func (s *Server) handleClearError(w http.ResponseWriter, _ *http.Request) {
	s.manager.ClearError()
	s.writeFullState(w)
}

func (s *Server) handleRelaunchAdmin(w http.ResponseWriter, _ *http.Request) {
	s.manager.Stop()
	if err := platform.RelaunchAsAdmin(); err != nil {
		writeError(w, http.StatusInternalServerError, "请求管理员权限失败："+err.Error())
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
	go func() {
		time.Sleep(250 * time.Millisecond)
		if s.onQuit != nil {
			s.onQuit()
		} else {
			os.Exit(0)
		}
	}()
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func writeError(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]string{"error": msg})
}
