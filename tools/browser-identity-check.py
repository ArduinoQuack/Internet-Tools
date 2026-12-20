#!/usr/bin/env python3
"""Serve a browser identity check on two origins using Python's standard library."""

import argparse
import http.server
import json
import re
import ssl
import threading
from urllib.parse import urlsplit

LOW = ["Sec-CH-UA", "Sec-CH-UA-Mobile", "Sec-CH-UA-Platform"]
HIGH = ["Sec-CH-UA-" + name for name in (
    "Arch", "Bitness", "Full-Version", "Full-Version-List", "Model",
    "Platform-Version", "WoW64", "Form-Factors",
)]

PAGE = """<!doctype html>
<html lang="en">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Browser identity check</title>
<style>
  :root { color-scheme: light dark; font: 100% system-ui, sans-serif; }
  body { margin: 1em auto; padding: 0 1em 2em; max-width: 68rem; }
  main { display: grid; gap: 1em; grid-template-columns: minmax(0,1fr); }
  section { padding: .7em 1em; border: 1px solid GrayText; border-radius: .75em; }
  h2 { font-size: 1.12rem; }
  pre { white-space: pre-wrap; overflow-wrap: anywhere; }
  button, input { font: inherit; padding: .4em; }
  iframe { width: 100%; height: 12rem; border: 1px solid GrayText; }
  @media (min-width: 48rem) { main { grid-template-columns: repeat(2,minmax(0,1fr)); } }
</style>
<h1>Browser identity check</h1>
<p><a href="/" target="_blank" rel="noopener">Open in a new tab</a> ·
   <a id="redirect">Follow a cross-origin redirect</a></p>
<p>Server served the <strong id="server-class">__CLASS__</strong> version on this request.
   Client-side classification is shown below.</p>
<main>
<section><h2>First request</h2><pre id="first"></pre></section>
<section><h2>Next request</h2><pre id="next">Waiting for request…</pre></section>
<section><h2>JavaScript identity</h2><pre id="js"></pre></section>
<section><h2>Viewport and input</h2><pre id="layout"></pre>
<label>Tap to open the keyboard <input id="keyboard" type="text" autocomplete="off"></label>
<p>Scroll, pinch to zoom or rotate the device to see the values change.</p></section>
<section><h2>Cross-origin frame</h2><pre id="frame">Waiting for frame…</pre><iframe title="Identity check on second origin"></iframe></section>
</main>
<script id="initial" type="application/json">__INITIAL__</script>
<script id="peer" type="application/json">__PEER__</script>
<script id="frame-flag" type="application/json">__FRAME__</script>
<script>
const read = id => JSON.parse(document.getElementById(id).textContent);
const display = (id, data) => { document.getElementById(id).textContent = JSON.stringify(data, null, 2); };
const peer = read('peer');
const inFrame = read('frame-flag');
const first = read('initial');
const matches = test => matchMedia(test).matches;
let pointers = 0, touchStarts = 0, scrolls = 0;
let lastPointer = null;

function updateLayout() {
  const viewport = visualViewport;
  display('layout', {
    layout: [innerWidth, innerHeight], screen: [screen.width, screen.height],
    visual: viewport && [viewport.width, viewport.height], scale: viewport && viewport.scale,
    dpr: devicePixelRatio, orientation: screen.orientation?.type,
    touchPoints: navigator.maxTouchPoints, coarsePointer: matches('(pointer: coarse)'),
    anyCoarsePointer: matches('(any-pointer: coarse)'), hover: matches('(hover: hover)'),
    narrowCssLayout: matches('(width < 48rem)'), gridColumns: getComputedStyle(document.querySelector('main')).gridTemplateColumns,
    lastPointer, pointerEvents: pointers, touchStarts, scrolls, scrollY,
    keyboardFieldFocused: document.activeElement.id === 'keyboard'
  });
}
addEventListener('resize', updateLayout);
window.visualViewport?.addEventListener('resize', updateLayout);
addEventListener('scroll', () => { scrolls++; updateLayout(); }, {passive: true});
addEventListener('pointerdown', e => { pointers++; lastPointer = e.pointerType; updateLayout(); }, {passive: true});
addEventListener('touchstart', () => { touchStarts++; updateLayout(); }, {passive: true});
document.addEventListener('focusin', updateLayout);
document.addEventListener('focusout', () => requestAnimationFrame(updateLayout));

async function inspect() {
  display('first', first);
  updateLayout();
  const data = navigator.userAgentData;
  const js = {
    userAgent: navigator.userAgent, platform: navigator.platform, vendor: navigator.vendor,
    clientClassification: data ? (data.mobile ? 'mobile' : 'desktop') :
      (/Android|Mobile/.test(navigator.userAgent) ? 'mobile' : 'desktop'),
    lowEntropy: data?.toJSON() ?? null, highEntropy: null, secureContext: isSecureContext
  };
  if (data) {
    try {
      js.highEntropy = await data.getHighEntropyValues([
        'architecture','bitness','formFactors','fullVersionList','model','platformVersion','uaFullVersion','wow64'
      ]);
    } catch (error) { js.highEntropy = String(error); }
  }
  display('js', js);
  let next;
  try {
    const response = await fetch('/echo', {cache: 'no-store'});
    next = await response.json();
  } catch (error) { next = String(error); }
  display('next', next);
  if (inFrame) parent.postMessage({kind: 'identity-check-frame', first, next, js}, peer);
}
const frame = document.querySelector('iframe');
if (inFrame) {
  frame.parentElement.remove();
} else {
  document.getElementById('redirect').href = '/redirect';
  addEventListener('message', event => {
    if (event.origin === peer && event.source === frame.contentWindow &&
        event.data?.kind === 'identity-check-frame') display('frame', event.data);
  });
  frame.src = peer + '/frame';
}
inspect();
</script>
"""


def inline_json(value):
    return json.dumps(value, ensure_ascii=True).replace("<", "\\u003c")


def origin(value):
    parsed = urlsplit(value)
    if (parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username is not None
            or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
        raise argparse.ArgumentTypeError("Use an HTTP or HTTPS origin with no path")
    return f"{parsed.scheme}://{parsed.netloc}"


class Check(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        path = urlsplit(self.path).path
        if path == "/redirect":
            self.send_response(302)
            self.send_header("Location", self.server.peer + "/")
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            return
        if path not in ("/", "/frame", "/echo"):
            self.send_error(404)
            return

        fields = {name: self.headers.get(name) for name in ["User-Agent", *LOW, *HIGH]}
        mobile_hint = fields["Sec-CH-UA-Mobile"]
        mobile = mobile_hint == "?1" if mobile_hint in ("?0", "?1") else bool(
            re.search(r"Android|Mobile", fields["User-Agent"] or "", re.IGNORECASE)
        )
        result = {"request": path, "serverClassification": "mobile" if mobile else "desktop", "headers": fields}
        if path == "/echo":
            content_type, body = "application/json", json.dumps(result).encode()
        else:
            content_type = "text/html; charset=utf-8"
            substitutions = {
                "__CLASS__": result["serverClassification"], "__INITIAL__": inline_json(result),
                "__PEER__": inline_json(self.server.peer), "__FRAME__": inline_json(path == "/frame"),
            }
            body = re.sub(r"__(?:CLASS|INITIAL|PEER|FRAME)__", lambda match: substitutions[match[0]], PAGE).encode()

        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Accept-CH", ", ".join(HIGH))
        self.send_header("Vary", ", ".join(["User-Agent", *LOW, *HIGH]))
        self.send_header("Permissions-Policy", ", ".join(
            f'{hint.lower()[4:]}=(self "{self.server.peer}")' for hint in [*LOW, *HIGH]
        ))
        self.end_headers()
        self.wfile.write(body)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind", default="127.0.0.1", help="Interface to listen on")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--peer-port", type=int, default=8766)
    parser.add_argument("--origin", type=origin, help="Origin visible to the browser for the first listener")
    parser.add_argument("--peer-origin", type=origin, help="Origin visible to the browser for the second listener")
    parser.add_argument("--cert", help="Trusted HTTPS certificate (PEM)")
    parser.add_argument("--key", help="HTTPS private key (PEM)")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("Supply both --cert and --key for HTTPS")
    if args.port == args.peer_port:
        parser.error("Use different ports")
    scheme = "https" if args.cert else "http"
    address = "127.0.0.1" if args.bind == "0.0.0.0" else args.bind
    origins = (args.origin or f"{scheme}://{address}:{args.port}",
               args.peer_origin or f"{scheme}://{address}:{args.peer_port}")
    if origins[0] == origins[1]:
        parser.error("Use different origins")
    servers = [http.server.ThreadingHTTPServer((args.bind, port), Check)
               for port in (args.port, args.peer_port)]
    if args.cert:
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.load_cert_chain(args.cert, args.key)
        for server in servers:
            server.socket = tls.wrap_socket(server.socket, server_side=True)
    for server, peer in zip(servers, reversed(origins)):
        server.peer = peer
        threading.Thread(target=server.serve_forever, daemon=True).start()
    print(f"{origins[0]}/  (frame and redirect: {origins[1]})", flush=True)
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        for server in servers:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    main()
