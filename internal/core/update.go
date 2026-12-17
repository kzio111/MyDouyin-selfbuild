package core

import (
	"bufio"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"sort"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"douyin/internal/netproxy"
)

// Mobile/TV self-update reads mobile-latest.json first (independent of
// desktop releases) and falls back to legacy SHA256SUMS +
// update-linux-amd64.json when mobile-latest.json is unavailable.
// The core fetches them, not the app: its TLS and CA bundle work on API 22
// boxes, it goes through the TV's proxy, and a reset connection to R2 is
// retried on GitHub (netproxy.WithReleaseMirror).

// releaseBase is where the release files are; tests point it elsewhere.
var releaseBase = "https://gh-proxy.com/https://github.com/kzio111/MyDouyin-selfbuild/releases/latest/download/"

// releaseFallback is the same files on GitHub, used when the mirror is down. The mirror caches by
// path, so a manifest can lag one release until its cache expires.
var releaseFallback = "https://github.com/kzio111/MyDouyin-selfbuild/releases/latest/download/"

// upstreamUpdateBase is the official download mirror. It is used only to discover the
// newest version (it is directly reachable and not cached); the APK always comes from
// this fork's own release.
var upstreamUpdateBase = "https://dl.imclawd.tech/mydouyin/"

// releaseBases lists every place this fork's release files live, best first.
func releaseBases() []string {
	bases := []string{releaseBase, releaseFallback}
	for _, extra := range []string{
		"https://ghproxy.net/https://github.com/kzio111/MyDouyin-selfbuild/releases/latest/download/",
	} {
		dup := false
		for _, have := range bases {
			if have == extra {
				dup = true
				break
			}
		}
		if !dup {
			bases = append(bases, extra)
		}
	}
	return bases
}

var (
	releaseOrderMu sync.Mutex
	releaseOrder   []string
)

// releaseBasesOrdered returns the bases in the order the last probe measured.
func releaseBasesOrdered() []string {
	releaseOrderMu.Lock()
	defer releaseOrderMu.Unlock()
	if len(releaseOrder) == 0 {
		return releaseBases()
	}
	return append([]string(nil), releaseOrder...)
}

// rankReleaseBases probes every base with a tiny request and remembers the fastest
// first. A source that fails the probe stays at the end as a last resort.
func rankReleaseBases(ctx context.Context, name string) []string {
	bases := releaseBases()
	type timed struct {
		base string
		wait time.Duration
	}
	ch := make(chan timed, len(bases))
	for _, base := range bases {
		go func(base string) {
			pctx, cancel := context.WithTimeout(ctx, 3*time.Second)
			defer cancel()
			req, err := http.NewRequestWithContext(pctx, http.MethodGet, base+name, nil)
			if err != nil {
				ch <- timed{base, time.Hour}
				return
			}
			start := time.Now()
			resp, err := updateClient.Do(req)
			if err != nil {
				ch <- timed{base, time.Hour}
				return
			}
			resp.Body.Close()
			if resp.StatusCode != http.StatusOK {
				ch <- timed{base, time.Hour}
				return
			}
			ch <- timed{base, time.Since(start)}
		}(base)
	}
	got := make([]timed, 0, len(bases))
	for range bases {
		got = append(got, <-ch)
	}
	sort.SliceStable(got, func(i, j int) bool { return got[i].wait < got[j].wait })
	out := make([]string, 0, len(got))
	for _, t := range got {
		out = append(out, t.base)
	}
	releaseOrderMu.Lock()
	releaseOrder = out
	releaseOrderMu.Unlock()
	return out
}

var updateProxy netproxy.Resolver

var updateClient = &http.Client{Transport: netproxy.WithReleaseMirror(netproxy.NewTransport(updateProxy.Proxy))}

// TVUpdate is GET /api/v1/update: the newest release, and the APK that
// upgrades this install in place.
type TVUpdate struct {
	Current string `json:"current"` // the running version, 0.2.90
	Latest  string `json:"latest"`  // the newest released version
	Newer   bool   `json:"newer"`
	Notes   string `json:"notes"`
	Asset   string `json:"asset"` // "" when the release has no APK this box runs
}

// TVDownload is /api/v1/update/download: the APK being fetched, or the
// checked file ready to install.
type TVDownload struct {
	State string `json:"state"` // "", "downloading", "ready" or "failed"
	Asset string `json:"asset"`
	Done  int64  `json:"done"`
	Total int64  `json:"total"`
	Path  string `json:"path"` // the APK, once its SHA-256 matched
	Error string `json:"error"`
}

const (
	dlDownloading = "downloading"
	dlReady       = "ready"
	dlFailed      = "failed"
)

type tvUpdater struct {
	mu     sync.Mutex
	sums   map[string]string // asset -> lowercase SHA-256 from the last check
	dl     TVDownload
	cancel context.CancelFunc
	gen    int // the current download's; an older one's goroutine leaves dl alone
}

type mobileManifest struct {
	Version string `json:"version"`
	Notes   string `json:"notes"`
	Assets  map[string]struct {
		SHA256 string `json:"sha256"`
	} `json:"assets"`
}

// legacyBuild is the Android 5.1 package (#144), a separate app id: it
// updates only from the api22 APKs, or the update would install a second app.
func legacyBuild(appVersion string) bool { return strings.HasSuffix(appVersion, "-api22") }

func tvPrefix(legacy bool) string {
	if legacy {
		return "mydouyin-tv-api22-"
	}
	return "mydouyin-tv-"
}

// parseVersion reads 0.2.91 from 0.2.91, v0.2.91, 0.2.91-tv or 0.2.91-tv-api22.
func parseVersion(s string) ([3]int, bool) {
	var v [3]int
	s, _, _ = strings.Cut(strings.TrimPrefix(strings.TrimSpace(s), "v"), "-")
	parts := strings.Split(s, ".")
	if len(parts) != 3 {
		return v, false
	}
	for i, p := range parts {
		n, err := strconv.Atoi(p)
		if err != nil || n < 0 {
			return v, false
		}
		v[i] = n
	}
	return v, true
}

// compareVersions orders two versions by number, so 0.2.100 is after 0.2.99.
func compareVersions(a, b string) int {
	va, _ := parseVersion(a)
	vb, _ := parseVersion(b)
	for i := range va {
		if va[i] != vb[i] {
			if va[i] < vb[i] {
				return -1
			}
			return 1
		}
	}
	return 0
}

// latestTVVersion is the newest version among the variant's APK names, as
// mydouyin-tv-0.2.91-arm64-v8a.apk gives 0.2.91.
func latestTVVersion(sums map[string]string, legacy bool) string {
	prefix, latest := tvPrefix(legacy), ""
	for name := range sums {
		rest, ok := strings.CutPrefix(name, prefix)
		if !ok || !strings.HasSuffix(name, ".apk") {
			continue
		}
		ver, _, _ := strings.Cut(rest, "-")
		if _, ok := parseVersion(ver); ok && (latest == "" || compareVersions(ver, latest) > 0) {
			latest = ver
		}
	}
	return latest
}

// pickTVAsset picks the APK for the device's ABIs (Build.SUPPORTED_ABIS,
// preferred first; a 64-bit chip on a 32-bit system lists armeabi-v7a only),
// else the universal one.
func pickTVAsset(sums map[string]string, version string, legacy bool, abis []string) string {
	base := tvPrefix(legacy) + version + "-"
	for _, abi := range abis {
		if abi != "arm64-v8a" && abi != "armeabi-v7a" {
			continue
		}
		if _, ok := sums[base+abi+".apk"]; ok {
			return base + abi + ".apk"
		}
	}
	if _, ok := sums[base+"universal.apk"]; ok {
		return base + "universal.apk"
	}
	return ""
}

// parseSums reads sha256sum's "<hex>  <name>" lines.
func parseSums(r io.Reader) map[string]string {
	out := map[string]string{}
	sc := bufio.NewScanner(r)
	for sc.Scan() {
		f := strings.Fields(sc.Text())
		if len(f) == 2 && len(f[0]) == 64 {
			out[strings.TrimPrefix(f[1], "*")] = strings.ToLower(f[0])
		}
	}
	return out
}

func releaseGetFrom(ctx context.Context, bases []string, name string) (*http.Response, error) {
	var lastErr error
	for _, base := range bases {
		if base == "" {
			continue
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, base+name, nil)
		if err != nil {
			return nil, err
		}
		resp, err := updateClient.Do(req)
		if err == nil && resp.StatusCode == http.StatusOK {
			return resp, nil
		}
		if resp != nil {
			resp.Body.Close()
			lastErr = fmt.Errorf("%s：HTTP %d", name, resp.StatusCode)
		} else {
			lastErr = err
		}
	}
	return nil, lastErr
}

// releaseOpen fetches name from every release base at once and returns the first
// successful response; the other attempts are cancelled. Used for the APK so one slow
// mirror cannot hold the whole update hostage.
func releaseOpen(ctx context.Context, name string) (*http.Response, error) {
	bases := releaseBasesOrdered()
	type result struct {
		idx  int
		resp *http.Response
		err  error
	}
	results := make(chan result, len(bases))
	cancels := make([]context.CancelFunc, len(bases))
	for i, base := range bases {
		actx, cancel := context.WithCancel(ctx)
		cancels[i] = cancel
		go func(i int, base string) {
			req, err := http.NewRequestWithContext(actx, http.MethodGet, base+name, nil)
			if err != nil {
				results <- result{idx: i, err: err}
				return
			}
			resp, err := updateClient.Do(req)
			if err != nil {
				results <- result{idx: i, err: err}
				return
			}
			if resp.StatusCode != http.StatusOK {
				resp.Body.Close()
				results <- result{idx: i, err: fmt.Errorf("%s：HTTP %d", name, resp.StatusCode)}
				return
			}
			results <- result{idx: i, resp: resp}
		}(i, base)
	}
	var lastErr error
	for i := 0; i < len(bases); i++ {
		r := <-results
		if r.resp != nil {
			for j, cancel := range cancels {
				if j != r.idx {
					cancel()
				}
			}
			return r.resp, nil
		}
		if r.err != nil {
			lastErr = r.err
		}
	}
	for _, cancel := range cancels {
		cancel()
	}
	return nil, lastErr
}

// releaseGet fetches a file of this fork's own release: mirror first, GitHub direct second.
func releaseGet(ctx context.Context, name string) (*http.Response, error) {
	return releaseGetFrom(ctx, []string{releaseBase, releaseFallback}, name)
}

func normalizeSHA256(s string) (string, bool) {
	s = strings.ToLower(strings.TrimSpace(s))
	if len(s) != 64 {
		return "", false
	}
	if _, err := hex.DecodeString(s); err != nil {
		return "", false
	}
	return s, true
}

// fetchMobileManifest reads mobile-latest.json when published. Any fetch
// error, non-200 status, malformed JSON, or empty valid asset set returns
// ok=false so checkUpdate falls back to SHA256SUMS + update-linux-amd64.json.
func fetchMobileManifest(ctx context.Context) (sums map[string]string, notes string, ok bool) {
	resp, err := releaseGet(ctx, "mobile-latest.json")
	if err != nil {
		return nil, "", false
	}
	defer resp.Body.Close()
	var m mobileManifest
	if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&m) != nil {
		return nil, "", false
	}
	sums = make(map[string]string, len(m.Assets))
	for name, a := range m.Assets {
		if name == "" || strings.Contains(name, "/") {
			continue
		}
		if sum, valid := normalizeSHA256(a.SHA256); valid {
			sums[name] = sum
		}
	}
	if len(sums) == 0 {
		return nil, "", false
	}
	return sums, strings.TrimSpace(m.Notes), true
}

// checkUpdate is GET /api/v1/update?abis=arm64-v8a,armeabi-v7a.
func (c *Core) checkUpdate(r *http.Request) (any, error) {
	_ = updateProxy.Set(c.env.settings.Get().ProxyURL)
	ctx, cancel := context.WithTimeout(r.Context(), 40*time.Second)
	defer cancel()
	// The upstream mirror is the reachable source of the latest version; the APK and its
	// hash come from this fork's own release below.
	resp, err := releaseGetFrom(ctx, []string{upstreamUpdateBase, releaseBase}, "SHA256SUMS")
	if err != nil {
		return nil, ErrUpstream(fmt.Errorf("连不上更新服务器：%w", err))
	}
	sums := parseSums(resp.Body)
	resp.Body.Close()

	legacy := legacyBuild(c.cfg.AppVersion)
	current, _, _ := strings.Cut(c.cfg.AppVersion, "-")
	latest := latestTVVersion(sums, legacy)
	if latest == "" {
		return nil, ErrUpstream(errors.New("最新的发布里没有电视版安装包"))
	}
	out := TVUpdate{Current: current, Latest: latest, Newer: compareVersions(latest, current) > 0}
	if out.Newer {
		var abis []string
		for _, a := range strings.Split(r.URL.Query().Get("abis"), ",") {
			if a = strings.TrimSpace(a); a != "" {
				abis = append(abis, a)
			}
		}
		out.Asset = pickTVAsset(sums, latest, legacy, abis)
		// Upstream's hash does not match this fork's re-signed APK. Take the hash from
		// our own release: the versioned manifest has a unique URL (never cached stale),
		// the plain manifest is the fallback.
		our := map[string]string{}
		if m, err := releaseOpen(ctx, "SHA256SUMS-"+latest); err == nil {
			our = parseSums(m.Body)
			m.Body.Close()
		}
		if our[out.Asset] == "" {
			if m, err := releaseOpen(ctx, "SHA256SUMS"); err == nil {
				our = parseSums(m.Body)
				m.Body.Close()
			}
		}
		if our[out.Asset] == "" {
			// Upstream released but this fork's build has not landed yet; report up to
			// date until the next check instead of failing the whole update screen.
			out.Newer = false
			out.Asset = ""
		} else {
			sums = our
		}
		if out.Newer {
			rankReleaseBases(ctx, "SHA256SUMS-"+latest)
		}
		notesCtx, notesCancel := context.WithTimeout(r.Context(), 12*time.Second)
		out.Notes = releaseNotes(notesCtx, latest)
		notesCancel()
	}
	if !out.Newer {
		sums = map[string]string{} // never let a download use upstream's hashes
	}
	c.update.mu.Lock()
	c.update.sums = sums
	c.update.mu.Unlock()
	return out, nil
}

// releaseNotes are the release's notes, from a desktop update manifest of
// the same version; none when it cannot be read.
func releaseNotes(ctx context.Context, version string) string {
	resp, err := releaseGetFrom(ctx, []string{upstreamUpdateBase, releaseBase}, "update-linux-amd64.json")
	if err != nil {
		return ""
	}
	defer resp.Body.Close()
	var m struct{ Version, Notes string }
	if json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&m) != nil || compareVersions(m.Version, version) != 0 {
		return ""
	}
	return strings.TrimSpace(m.Notes)
}

func (c *Core) updateDir() string { return filepath.Join(c.env.cacheDir, "update") }

// downloadStatus is GET /api/v1/update/download.
func (c *Core) downloadStatus(*http.Request) (any, error) {
	c.update.mu.Lock()
	defer c.update.mu.Unlock()
	return c.update.dl, nil
}

// startDownload is POST /api/v1/update/download {asset}: one APK the last
// check named, fetched in the background; asking again while it runs
// answers how far it got.
func (c *Core) startDownload(r *http.Request) (any, error) {
	var body struct {
		Asset string `json:"asset"`
	}
	if err := decodeBody(r, &body); err != nil {
		return nil, err
	}
	u := &c.update
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.dl.State == dlDownloading {
		return u.dl, nil
	}
	sum := u.sums[body.Asset]
	if sum == "" || !strings.HasPrefix(body.Asset, "mydouyin-tv-") {
		return nil, errBadRequest("先检查更新")
	}
	ctx, cancel := context.WithCancel(context.Background())
	u.gen++
	gen := u.gen
	u.cancel = cancel
	u.dl = TVDownload{State: dlDownloading, Asset: body.Asset}
	go func() {
		defer cancel()
		dir := filepath.Join(c.updateDir(), strconv.Itoa(gen))
		path, err := downloadAPK(ctx, c.updateDir(), dir, body.Asset, sum, func(done, total int64) {
			u.mu.Lock()
			if u.gen == gen {
				u.dl.Done, u.dl.Total = done, total
			}
			u.mu.Unlock()
		})
		u.mu.Lock()
		defer u.mu.Unlock()
		if u.gen != gen {
			return
		}
		switch {
		case ctx.Err() != nil:
			u.dl = TVDownload{}
		case err != nil:
			u.dl.State, u.dl.Error = dlFailed, err.Error()
		default:
			u.dl.State, u.dl.Path, u.dl.Total = dlReady, path, u.dl.Done
		}
	}()
	return u.dl, nil
}

// cancelDownload is DELETE /api/v1/update/download.
func (c *Core) cancelDownload(*http.Request) (any, error) {
	u := &c.update
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.cancel != nil {
		u.cancel()
	}
	u.gen++
	u.dl = TVDownload{}
	return u.dl, nil
}

// downloadAPK fetches asset into dir as a .part file, checks its SHA-256 and
// renames it, so dir never holds a cut-off APK. It first clears root, where
// earlier updates left their APKs.
//
// The transfer is retried across the release bases: a source that stalls (no bytes for 15 s)
// or errors is abandoned, and the next one resumes from the bytes already written (HTTP
// Range) instead of starting over.
func downloadAPK(ctx context.Context, root, dir, asset, sum string, progress func(done, total int64)) (string, error) {
	_ = os.RemoveAll(root)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return "", err
	}
	part := filepath.Join(dir, asset+".part")
	f, err := os.Create(part)
	if err != nil {
		return "", err
	}
	bases := releaseBasesOrdered()
	if len(bases) == 0 {
		bases = releaseBases()
	}
	var lastErr error
	for round := 0; round < 2; round++ {
		for _, base := range bases {
			if ctx.Err() != nil {
				break
			}
			done, de := downloadFromBase(ctx, base, asset, f, progress)
			if de == nil && done {
				if cerr := f.Close(); cerr != nil {
					os.Remove(part)
					return "", cerr
				}
				if err := verifyDownloadedFile(part, sum); err != nil {
					os.Remove(part)
					return "", err
				}
				final := filepath.Join(dir, asset)
				if err := os.Rename(part, final); err != nil {
					return "", err
				}
				return final, nil
			}
			if de != nil {
				lastErr = de
			}
		}
	}
	f.Close()
	os.Remove(part)
	if lastErr == nil {
		lastErr = errors.New("所有下载源都不可用")
	}
	return "", fmt.Errorf("下载中断：%w", lastErr)
}

// downloadFromBase fetches asset from base, resuming at the current size of f.
func downloadFromBase(ctx context.Context, base, asset string, f *os.File, progress func(done, total int64)) (bool, error) {
	off, err := f.Seek(0, io.SeekCurrent)
	if err != nil {
		return false, err
	}
	reqCtx, cancel := context.WithCancel(ctx)
	defer cancel()
	req, err := http.NewRequestWithContext(reqCtx, http.MethodGet, base+asset, nil)
	if err != nil {
		return false, err
	}
	if off > 0 {
		req.Header.Set("Range", fmt.Sprintf("bytes=%d-", off))
	}
	resp, err := updateClient.Do(req)
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()
	switch resp.StatusCode {
	case http.StatusOK:
		if off > 0 {
			if err := f.Truncate(0); err != nil {
				return false, err
			}
			if _, err := f.Seek(0, io.SeekStart); err != nil {
				return false, err
			}
			off = 0
		}
	case http.StatusPartialContent:
		if off == 0 {
			if err := f.Truncate(0); err != nil {
				return false, err
			}
			if _, err := f.Seek(0, io.SeekStart); err != nil {
				return false, err
			}
		}
	default:
		return false, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	total := off + resp.ContentLength
	if resp.ContentLength < 0 {
		total = -1
	}
	var lastActive int64
	atomic.StoreInt64(&lastActive, time.Now().UnixNano())
	stopWatch := make(chan struct{})
	go func() {
		ticker := time.NewTicker(2 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-stopWatch:
				return
			case <-ticker.C:
				if time.Since(time.Unix(0, atomic.LoadInt64(&lastActive))) > 15*time.Second {
					cancel()
					return
				}
			}
		}
	}()
	defer close(stopWatch)
	buf := make([]byte, 64*1024)
	written := off
	for {
		n, er := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := f.Write(buf[:n]); werr != nil {
				return false, werr
			}
			written += int64(n)
			atomic.StoreInt64(&lastActive, time.Now().UnixNano())
			if progress != nil {
				progress(written, total)
			}
		}
		if er == io.EOF {
			return true, nil
		}
		if er != nil {
			return false, er
		}
	}
}

func verifyDownloadedFile(path, want string) error {
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return err
	}
	if hex.EncodeToString(h.Sum(nil)) != want {
		return errors.New("安装包校验失败（SHA-256 不符），请重试")
	}
	return nil
}