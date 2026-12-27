//go:build !windows

package main

import "fmt"

func runWindow(url string, _ string) {
	fmt.Printf("Z Desktop UI listening at %s\n", url)
	select {}
}
