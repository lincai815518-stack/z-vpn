//go:build windows

package main

import (
	"os"
	"path/filepath"

	"github.com/jchv/go-webview2"
	"github.com/lincai815518-stack/z-vpn/desktop/internal/platform"
)

func runWindow(url string, dataDir string) {
	wvDataDir := filepath.Join(dataDir, "WebView2")
	if localAppData := os.Getenv("LOCALAPPDATA"); localAppData != "" {
		wvDataDir = filepath.Join(localAppData, "Z", "WebView2")
	}
	_ = os.MkdirAll(wvDataDir, 0o755)

	w := webview2.NewWithOptions(webview2.WebViewOptions{
		Debug:     false,
		AutoFocus: true,
		DataPath:  wvDataDir,
		WindowOptions: webview2.WindowOptions{
			Title:  "Z",
			Width:  440,
			Height: 760,
			IconId: 1,
			Center: true,
		},
	})
	if w == nil {
		// Graceful fallback if WebView2 runtime is not installed on an older Windows machine
		_ = platform.OpenURLInBrowser(url)
		select {}
	}
	defer w.Destroy()

	w.SetSize(440, 760, webview2.HintNone)
	w.SetSize(380, 620, webview2.HintMin)
	w.Navigate(url)
	w.Run()
}
