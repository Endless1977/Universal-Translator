// Universal Translator – Windows portable.
//
// One .exe without installation: it contains the HTML app, serves it on
// http://127.0.0.1:<port>, forwards /ollama/* to Ollama (no CORS setup needed)
// and opens the app in its own Chrome or Edge window (app mode). When that
// window is closed, the program stops.
package main

import (
	"embed"
	"encoding/json"
	"flag"
	"fmt"
	"io/fs"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

//go:embed web
var webFiles embed.FS

const version = "1.0"

func main() {
	ollama := flag.String("ollama", envOr("OLLAMA_URL", "http://127.0.0.1:11434"), "Ollama address")
	port := flag.Int("port", 8765, "local port (0 = random)")
	browser := flag.String("browser", "auto", "auto | chrome | edge | default | none")
	flag.Parse()

	exeDir := exeDirectory()
	if lf, err := os.OpenFile(filepath.Join(exeDir, "UniversalTranslator.log"), os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o644); err == nil {
		log.SetOutput(lf)
		defer lf.Close()
	}

	target, err := url.Parse(normalizeOllama(*ollama))
	if err != nil {
		log.Fatalf("bad ollama url: %v", err)
	}

	sub, _ := fs.Sub(webFiles, "web")
	mux := http.NewServeMux()
	mux.Handle("/", noCache(http.FileServer(http.FS(sub))))
	mux.HandleFunc("/api/info", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(map[string]string{"app": "universal-translator", "version": version, "ollama": target.String()})
	})
	proxy := httputil.NewSingleHostReverseProxy(target)
	baseDirector := proxy.Director
	proxy.Director = func(r *http.Request) {
		baseDirector(r)
		r.URL.Path = strings.TrimPrefix(r.URL.Path, "/ollama")
		if r.URL.Path == "" {
			r.URL.Path = "/"
		}
		r.Host = target.Host
		r.Header.Del("Origin") // Ollama checks Origin; we are a trusted local proxy
		r.Header.Del("Referer")
	}
	proxy.ErrorHandler = func(w http.ResponseWriter, r *http.Request, err error) {
		http.Error(w, "Ollama niet bereikbaar op "+target.String()+": "+err.Error(), http.StatusBadGateway)
	}
	mux.Handle("/ollama/", proxy)

	ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", *port))
	if err != nil {
		ln, err = net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			log.Fatalf("listen: %v", err)
		}
	}
	addr := "http://" + ln.Addr().String() + "/"
	log.Printf("Universal Translator %s on %s (ollama: %s)", version, addr, target)
	fmt.Println("Universal Translator draait op", addr)

	go func() { log.Fatal(http.Serve(ln, mux)) }()

	if *browser == "none" {
		select {}
	}
	cmd := openApp(addr, *browser, filepath.Join(exeDir, "UniversalTranslator-data"))
	if cmd == nil {
		// Opened in the default browser: we cannot tell when it closes, keep serving.
		select {}
	}
	start := time.Now()
	cmd.Wait()
	if time.Since(start) < 3*time.Second {
		// The browser handed off to an already-running instance; keep serving.
		select {}
	}
}

// openApp starts Chrome/Edge in app mode with a private profile next to the exe,
// so the window behaves like a real app and microphone permission is remembered.
func openApp(addr, which, profile string) *exec.Cmd {
	var candidates []string
	chrome := browserPaths("Google", "Chrome", "chrome.exe")
	edge := browserPaths("Microsoft", "Edge", "msedge.exe")
	switch which {
	case "chrome":
		candidates = chrome
	case "edge":
		candidates = edge
	case "default":
	default:
		// Chrome first: it has the built-in offline translator; Edge as fallback.
		candidates = append(chrome, edge...)
	}
	for _, p := range candidates {
		if _, err := os.Stat(p); err != nil {
			continue
		}
		cmd := exec.Command(p,
			"--app="+addr,
			"--user-data-dir="+profile,
			"--window-size=520,900",
			"--no-first-run",
			"--no-default-browser-check",
			"--autoplay-policy=no-user-gesture-required",
		)
		if err := cmd.Start(); err == nil {
			log.Printf("opened %s", p)
			return cmd
		}
	}
	openDefault(addr)
	return nil
}

func browserPaths(vendor, product, exe string) []string {
	if runtime.GOOS != "windows" {
		return nil
	}
	var out []string
	for _, env := range []string{"ProgramFiles", "ProgramFiles(x86)", "LocalAppData"} {
		if base := os.Getenv(env); base != "" {
			out = append(out, filepath.Join(base, vendor, product, "Application", exe))
		}
	}
	return out
}

func openDefault(addr string) {
	switch runtime.GOOS {
	case "windows":
		exec.Command("rundll32", "url.dll,FileProtocolHandler", addr).Start()
	case "darwin":
		exec.Command("open", addr).Start()
	default:
		exec.Command("xdg-open", addr).Start()
	}
}

func noCache(h http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-cache")
		h.ServeHTTP(w, r)
	})
}

func normalizeOllama(u string) string {
	u = strings.TrimRight(strings.TrimSpace(u), "/")
	if !strings.HasPrefix(u, "http://") && !strings.HasPrefix(u, "https://") {
		u = "http://" + u
	}
	if h, err := url.Parse(u); err == nil && h.Port() == "" {
		u += ":11434"
	}
	return u
}

func envOr(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func exeDirectory() string {
	if p, err := os.Executable(); err == nil {
		return filepath.Dir(p)
	}
	return "."
}
