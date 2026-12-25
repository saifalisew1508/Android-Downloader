#!/usr/bin/env bash
set -Eeuo pipefail
mkdir -p screenshots diagnostics
rm -f screenshots/*.png
attempt="$(date +%s)"
logdir="diagnostics/$attempt"
mkdir -p "$logdir"
fixture=$(mktemp -d)
server=""
collector=""
logger=""
collect_frames(){
  local name tmp
  for name in $(timeout 5 adb shell run-as com.saif.downloader ls files/screenshots 2>/dev/null | tr -d '\r' || true); do
    [[ "$name" == *.png ]] || continue
    [[ -s "screenshots/$name" ]] && continue
    tmp="screenshots/$name.$BASHPID.part"
    if timeout 10 adb exec-out run-as com.saif.downloader cat "files/screenshots/$name" > "$tmp" && [[ -s "$tmp" ]]; then
      mv -f "$tmp" "screenshots/$name"
      echo "Collected $name"
    else
      rm -f "$tmp"
    fi
  done
}
cleanup(){
  set +e
  if [[ -n "$collector" ]]; then kill "$collector" 2>/dev/null; wait "$collector" 2>/dev/null; fi
  collect_frames
  mkdir -p "$logdir/screenshots"
  cp screenshots/*.png "$logdir/screenshots/" 2>/dev/null
  timeout 5 adb logcat -d -b crash > "$logdir/crash.log" 2>&1
  if [[ -n "$logger" ]]; then kill "$logger" 2>/dev/null; wait "$logger" 2>/dev/null; fi
  free -m > "$logdir/final-memory.txt"
  cp /tmp/downloader-fixture.log "$logdir/fixture.log" 2>/dev/null
  if [[ -n "$server" ]]; then kill "$server" 2>/dev/null; fi
  rm -rf "$fixture"
}
trap cleanup EXIT
free -m > "$logdir/initial-memory.txt"
adb shell getprop ro.build.version.sdk > "$logdir/android-api.txt"
adb logcat -v threadtime -b all > "$logdir/logcat.txt" 2>&1 &
logger=$!
if [[ "${VELOX_GLASS_TEST:-}" != "true" ]]; then
ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=640x360:rate=12' -t 2 -c:v libx264 -profile:v baseline -threads 2 -preset ultrafast -pix_fmt yuv420p -movflags +faststart "$fixture/sample.mp4"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=1280x720:rate=12' -t 2 -c:v libx264 -profile:v baseline -threads 2 -preset ultrafast -pix_fmt yuv420p -movflags +faststart "$fixture/sample720.mp4"
ffmpeg -hide_banner -loglevel error -i "$fixture/sample.mp4" -frames:v 1 "$fixture/poster.jpg"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=320x180:rate=12' -t 6 -c:v libx264 -threads 2 -g 12 -sc_threshold 0 -preset ultrafast -f hls -hls_time 1 -hls_list_size 0 "$fixture/movie.m3u8"
cat > "$fixture/index.html" <<'HTML'
<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Color motion · Sample video</title>
<meta property="og:title" content="Color motion · Sample video">
<meta property="og:image" content="/poster.jpg">
<script type="application/ld+json">{"@type":"VideoObject","name":"Color motion · Sample video","contentUrl":"/sample.mp4","thumbnailUrl":"/poster.jpg","duration":"PT2S"}</script>
<style>body{font:18px system-ui;color:#18314b;background:#edf4fa;padding:20px}video{width:100%;border-radius:18px}h1{font-size:25px}</style></head>
<body><h1>Color motion</h1><video controls preload="metadata" poster="/poster.jpg" src="/sample.mp4"></video><p>Local test clip · 2 seconds · 360p</p></body></html>
HTML
sed 's|src="/sample.mp4"|src="/start.mp4"|' "$fixture/index.html" > "$fixture/player.html"
# WebView media loading needs proper byte-range responses, including on loopback.
python3 - "$fixture" >/tmp/downloader-fixture.log 2>&1 <<'PYTHON' &
import os, re, sys, time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
class Handler(SimpleHTTPRequestHandler):
    extensions_map = {**SimpleHTTPRequestHandler.extensions_map, ".ts": "video/mp2t", ".m3u8": "application/vnd.apple.mpegurl"}
    def send_head(self):
        self.remaining = None
        if self.path.endswith(".ts"):
            time.sleep(0.8)
        if self.path == "/start.mp4":
            self.send_response(302)
            self.send_header("Location", "/sample.mp4?quality=360&file=a%2Bb")
            self.end_headers()
            return None
        if self.path.startswith("/sample.mp4?") and self.headers.get("Range") == "bytes=0-131071":
            self.send_error(403)
            return None
        path = self.translate_path(self.path)
        match = re.fullmatch(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if not match or not os.path.isfile(path):
            return super().send_head()
        size = os.path.getsize(path)
        start = int(match[1]); end = min(int(match[2]) if match[2] else size-1, size-1)
        if start > end:
            self.send_error(416); return None
        f = open(path, "rb"); f.seek(start)
        self.remaining = end-start+1
        self.send_response(206)
        self.send_header("Content-Type", self.guess_type(path))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Content-Length", str(self.remaining))
        self.end_headers()
        return f
    def copyfile(self, source, output):
        if self.remaining is None: return super().copyfile(source, output)
        while self.remaining:
            chunk = source.read(min(65536, self.remaining))
            if not chunk: break
            output.write(chunk); self.remaining -= len(chunk)
os.chdir(sys.argv[1])
ThreadingHTTPServer(("127.0.0.1", 8765), Handler).serve_forever()
PYTHON
server=$!
for attempt_no in {1..20}; do curl -fsS http://127.0.0.1:8765/index.html -o /dev/null && break; sleep 0.5; done
curl -fsS http://127.0.0.1:8765/index.html -o /dev/null
test "$(curl -sSL -H 'Range: bytes=0-131071' -o /dev/null -w '%{http_code}' http://127.0.0.1:8765/start.mp4)" = 403
echo "Reproduced HTTP 403 on the old metadata request"
adb reverse tcp:8765 tcp:8765
fi
adb shell settings put system system_locales en-US || true
adb shell input keyevent 82
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Copy completed screenshots to the host while the test is running, not only at shutdown.
(while true; do collect_frames; sleep 2; done) &
collector=$!
run_test(){
  local method="$1"
  timeout 230 adb shell am instrument -w -r -e class "com.saif.downloader.ScreenshotTest#$method" com.saif.downloader.test/androidx.test.runner.AndroidJUnitRunner | tee "$logdir/$method.log"
  grep -q 'OK (1 test)' "$logdir/$method.log"
}
if [[ "${VELOX_GLASS_TEST:-}" == "true" ]]; then
  run_test captureGlass
  adb logcat -d -s DownloaderScreenshots:I | grep "Resolver test" || true
  collect_frames
  test "$(find screenshots -maxdepth 1 -type f -name '*.png' | wc -l)" -ge 6
  exit 0
fi
run_test captureActualApp
adb exec-out run-as com.saif.downloader cat files/verified-output.mp4 > "$fixture/downloaded.mp4"
cmp "$fixture/sample.mp4" "$fixture/downloaded.mp4"
echo "Downloaded MP4 matches the original byte for byte"
collect_frames
test "$(find screenshots -maxdepth 1 -type f -name '*.png' | wc -l)" -ge 6
# The six screenshots are safely on the host before running the quality-switch regression.
run_test retainsBothObservedQualities

run_test resumeHls
adb exec-out run-as com.saif.downloader cat files/verified-stream.ts > "$fixture/saved.ts"
cat "$fixture"/movie*.ts > "$fixture/original.ts"
cmp "$fixture/original.ts" "$fixture/saved.ts"
test "$(grep -c 'GET /movie0.ts ' /tmp/downloader-fixture.log)" = 1
echo "HLS pause/resume verified without re-fetching the first segment"
