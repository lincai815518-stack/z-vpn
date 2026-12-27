package main

import (
	"fmt"
	"os"
	"os/signal"
	"path/filepath"
	"runtime"
	"syscall"

	"github.com/lincai815518-stack/z-vpn/desktop/internal/core"
	"github.com/lincai815518-stack/z-vpn/desktop/internal/engine"
	"github.com/lincai815518-stack/z-vpn/desktop/internal/ui"
)

func main() {
	exePath, err := os.Executable()
	if err != nil {
		fmt.Fprintf(os.Stderr, "failed to locate executable: %v\n", err)
		os.Exit(1)
	}
	exeDir := filepath.Dir(exePath)

	dataDir := resolveDataDir(exeDir)
	store, err := core.NewStore(dataDir)
	if err != nil {
		fmt.Fprintf(os.Stderr, "failed to initialize config store: %v\n", err)
		os.Exit(1)
	}

	singBoxName := "sing-box"
	if runtime.GOOS == "windows" {
		singBoxName = "sing-box.exe"
	}
	paths := engine.Paths{
		SingBoxBin:    resolveAssetPath(exeDir, filepath.Join("bin", singBoxName), singBoxName),
		GeositeCNPath: resolveAssetPath(exeDir, filepath.Join("rules", "geosite-cn.srs"), "geosite-cn.srs"),
		GeoipCNPath:   resolveAssetPath(exeDir, filepath.Join("rules", "geoip-cn.srs"), "geoip-cn.srs"),
		DataDir:       dataDir,
	}

	manager := engine.NewManager(store, paths)
	defer manager.Stop()

	quitCh := make(chan struct{}, 1)
	triggerQuit := func() {
		select {
		case quitCh <- struct{}{}:
		default:
		}
	}

	srv, err := ui.StartServer(store, manager, triggerQuit)
	if err != nil {
		fmt.Fprintf(os.Stderr, "failed to start local UI server: %v\n", err)
		os.Exit(1)
	}
	defer srv.Close()

	// Graceful shutdown on OS signals
	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, os.Interrupt, syscall.SIGTERM)
	go func() {
		select {
		case <-sigCh:
		case <-quitCh:
		}
		manager.Stop()
		srv.Close()
		os.Exit(0)
	}()

	runWindow(srv.URL(), dataDir)
}

func resolveDataDir(exeDir string) string {
	if cfgDir, err := os.UserConfigDir(); err == nil && cfgDir != "" {
		return filepath.Join(cfgDir, "Z")
	}
	return filepath.Join(exeDir, "data")
}

func resolveAssetPath(exeDir string, candidates ...string) string {
	for _, rel := range candidates {
		p := filepath.Join(exeDir, rel)
		if _, err := os.Stat(p); err == nil {
			return p
		}
	}
	return filepath.Join(exeDir, candidates[0])
}
