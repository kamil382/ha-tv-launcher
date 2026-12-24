"""Obcy serwer: zapisuje, czy launcher wysłał mu token."""
import http.server
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(s):
        open("/tmp/evil.log", "a").write(f"{s.path} auth={s.headers.get('Authorization')}\n"); s.send_response(404); s.end_headers()
    do_POST = do_GET
    def log_message(s, *a): pass
http.server.ThreadingHTTPServer(("", 9999), H).serve_forever()
