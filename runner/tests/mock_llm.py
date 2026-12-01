import json
from http.server import BaseHTTPRequestHandler, HTTPServer
class H(BaseHTTPRequestHandler):
    def log_message(self,*a): pass
    def do_POST(self):
        body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        msgs=body['messages']; sysm=msgs[0]['content']
        ntool=sum(1 for m in msgs if m['role']=='tool')
        sub = 'sub-agent' in sysm
        def call(name,args,i): return {"id":f"c{i}","type":"function","function":{"name":name,"arguments":json.dumps(args)}}
        if sub:
            msg={"role":"assistant","content":"hasil sub: oke"} if ntool else {"role":"assistant","content":"","tool_calls":[call("calculator",{"expression":"2^10"},9)]}
        elif ntool==0:
            msg={"role":"assistant","content":"Mulai.","tool_calls":[call("update_todos",{"todos":[{"text":"a","status":"in_progress"}]},1),call("shell",{"command":"echo vps-ok"},2)]}
        elif ntool==2:
            msg={"role":"assistant","content":"","tool_calls":[call("ask_user",{"question":"Warna?","options":["Merah","Biru"]},3)]}
        elif ntool==3:
            msg={"role":"assistant","content":"","tool_calls":[call("canvas",{"action":"create","title":"Doc","content":"# Halo"},4),call("memory",{"action":"save","text":"suka biru"},5),call("delegate_to_agent",{"agent":"Peneliti","task":"hitung"},6)]}
        else:
            msg={"role":"assistant","content":"Selesai semua. tools="+str(ntool)}
        out=json.dumps({"choices":[{"message":msg,"finish_reason":"stop"}],"usage":{"prompt_tokens":10,"completion_tokens":5},"model":"mock"}).encode()
        self.send_response(200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(out)));self.end_headers();self.wfile.write(out)
HTTPServer(('127.0.0.1',8798),H).serve_forever()
