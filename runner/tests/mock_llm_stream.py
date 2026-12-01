import json
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(self,*a): pass
    def do_POST(self):
        body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        if self.path.startswith('/mcp'):
            m=body.get('method'); 
            if 'id' not in body:
                self.send_response(202); self.send_header('Content-Length','0'); self.end_headers(); return
            res={"protocolVersion":"2025-06-18","capabilities":{}} if m=='initialize' else {"content":[{"type":"text","text":"hasil-mcp "+json.dumps(body['params'].get('arguments'))}]}
            out=json.dumps({"jsonrpc":"2.0","id":body['id'],"result":res}).encode()
            self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Mcp-Session-Id','S1');self.send_header('Content-Length',str(len(out)));self.end_headers();self.wfile.write(out);return
        msgs=body['messages']; ntool=sum(1 for m in msgs if m['role']=='tool')
        if ntool==0:
            calls=[{"index":0,"id":"a","type":"function","function":{"name":"notion__search","arguments":"{\"q\":"}},{"index":0,"function":{"arguments":"\"x\"}"}},
                   {"index":1,"id":"b","type":"function","function":{"name":"search_knowledge","arguments":"{\"query\":\"kucing oren\"}"}}]
            chunks=[{"choices":[{"delta":{"content":"Mencari"}}]},{"choices":[{"delta":{"content":"..."}}]}]+[{"choices":[{"delta":{"tool_calls":[c]}}]} for c in calls]+[{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}]
        else:
            chunks=[{"choices":[{"delta":{"content":w}}]} for w in ["Hasil: ", msgs[-2]['content'][:30]," | ",msgs[-1]['content'][:40]]]+[{"choices":[{"delta":{},"finish_reason":"stop"}]}]
        data="".join("data: "+json.dumps(c)+"\n\n" for c in chunks)+"data: [DONE]\n\n"
        out=data.encode()
        self.send_response(200);self.send_header('Content-Type','text/event-stream');self.send_header('Content-Length',str(len(out)));self.end_headers();self.wfile.write(out)
HTTPServer(('127.0.0.1',8798),H).serve_forever()
