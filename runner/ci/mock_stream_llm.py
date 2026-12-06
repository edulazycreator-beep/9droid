# Model tiruan untuk CI: menjawab dengan stream (pikiran → tool write_files → teks), sedikit demi sedikit.
import json,time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
class H(BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(self,*a):pass
    def do_POST(self):
        b=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        has_tool=any(m.get("role")=="tool" for m in b["messages"])
        self.send_response(200);self.send_header("Content-Type","text/event-stream");self.send_header("Connection","close");self.end_headers()
        def ch(d,fin=None):
            self.wfile.write(("data: "+json.dumps({"model":"m","choices":[{"delta":d,"finish_reason":fin}]})+"\n\n").encode());self.wfile.flush();time.sleep(0.03)
        for w in "Saya pikir dulu sebentar ya".split(): ch({"reasoning_content":w+" "})
        if not has_tool:
            ch({"tool_calls":[{"index":0,"id":"c1","function":{"name":"write_files","arguments":""}}]})
            a=json.dumps({"files":[{"path":"app/Hello.kt","content":"fun main() {\n    println(\"halo é\")\n}\n"}]})
            for i in range(0,len(a),6): ch({"tool_calls":[{"index":0,"function":{"arguments":a[i:i+6]}}]})
            ch({},"tool_calls")
        else:
            for w in "Halo! Ini **jawaban** yang mengalir kata demi kata seperti Claude.\n\n```kotlin\nval x = 1\n```\nSelesai.".split(" "): ch({"content":w+" "})
            ch({},"stop")
        self.wfile.write(b"data: [DONE]\n\n");self.close_connection=True
import sys
ThreadingHTTPServer(("127.0.0.1",int(sys.argv[1]) if len(sys.argv)>1 else 8798),H).serve_forever()
