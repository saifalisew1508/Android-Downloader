#!/usr/bin/env bash
set -Eeuo pipefail
mkdir -p screenshots
fixture=$(mktemp -d)
server=""
collect(){
  if adb shell run-as com.saif.downloader ls files/screenshots >/dev/null 2>&1; then
    for name in $(adb shell run-as com.saif.downloader ls files/screenshots | tr -d '\r'); do
      [[ "$name" == *.png ]] || continue
      adb exec-out run-as com.saif.downloader cat "files/screenshots/$name" > "screenshots/$name"
    done
  fi
  if [[ -n "$server" ]]; then kill "$server" 2>/dev/null || true; fi
  rm -rf "$fixture"
}
trap collect EXIT
ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=640x360:rate=24' -t 5 -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$fixture/sample.mp4"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'testsrc2=size=1280x720:rate=24' -t 5 -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$fixture/sample720.mp4"
ffmpeg -hide_banner -loglevel error -i "$fixture/sample.mp4" -frames:v 1 "$fixture/poster.jpg"
cat > "$fixture/index.html" <<'HTML'
<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1"><title>Color motion · Sample video</title>
<meta property="og:title" content="Color motion · Sample video">
<meta property="og:image" content="/poster.jpg">
<script type="application/ld+json">{"@type":"VideoObject","name":"Color motion · Sample video","contentUrl":"/sample.mp4","thumbnailUrl":"/poster.jpg","duration":"PT5S"}</script>
<style>body{font:18px system-ui;color:#18314b;background:#edf4fa;padding:20px}video{width:100%;border-radius:18px}h1{font-size:25px}</style></head>
<body><h1>Color motion</h1><video controls preload="metadata" poster="/poster.jpg" src="/sample.mp4"></video><p>Local test clip · 5 seconds · 360p</p></body></html>
HTML
# WebView media loading needs proper byte-range responses, including on loopback.
python3 - "$fixture" >/tmp/downloader-fixture.log 2>&1 <<'PYTHON' &
import os, re, sys
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
class Handler(SimpleHTTPRequestHandler):
    def send_head(self):
        self.remaining = None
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
adb reverse tcp:8765 tcp:8765
adb shell settings put system system_locales en-US || true
adb shell input keyevent 82
gradle :app:assembleDebugAndroidTest --no-daemon
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
timeout 180 adb shell am instrument -w -r com.saif.downloader.test/androidx.test.runner.AndroidJUnitRunner | tee screenshots/instrumentation.log
# Manual ADB instrumentation keeps the target app installed until screenshot collection.
grep -q 'OK (1 test)' screenshots/instrumentation.log
collect
trap - EXIT
test "$(find screenshots -maxdepth 1 -type f -name '*.png' | wc -l)" -eq 6

