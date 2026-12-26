import sys,os,json,threading,http.server,tempfile,time
os.environ["DATA_DIR"]=os.environ["RUNNER_DATA"]=tempfile.mkdtemp()
sys.path.insert(0,os.path.dirname(os.path.dirname(os.path.abspath(__file__)))); import server as s
from pathlib import Path
print("DATA",s.DATA)
full=json.dumps({"files":[{"path":"a.css","content":"x"*300},{"path":"b.html","content":"<h1>\u00e9 \"q\"\n</h1>"}],"z":1})
for i in range(1,len(full)):
    r=s.close_partial(full[:i]); assert r is None or isinstance(r[0],dict)
site="<!DOCTYPE html>\n<html><body>\n"+"\n".join(f"<section id='s{i}'><p>Paragraf nomor {i} \u2728 tentang kopi</p></section>" for i in range(400))+"\n</body></html>"
state={"n":0,"pos":0,"mode":"wf","bodies":[]}
CH=6000
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self,*a):pass
    def do_POST(self):
        b=json.loads(self.rfile.read(int(self.headers["Content-Length"]))); state["n"]+=1; state["bodies"].append(b)
        def out(o,code=200):
            d=json.dumps(o).encode(); self.send_response(code); self.send_header("Content-Length",str(len(d))); self.end_headers(); self.wfile.write(d)
        if b["max_tokens"]>8192: return out({"error":{"message":"max_tokens must be <= 8192"}},400)
        for m in b["messages"]:
            for c in m.get("tool_calls") or []: json.loads(c["function"]["arguments"])
        m=state["mode"]
        if m=="bad": return out({"choices":[{"message":{"content":"","tool_calls":[{"id":f"c{state['n']}","type":"function","function":{"name":"shell","arguments":'{"command":"aaa'}}]},"finish_reason":"length"}]})
        if state["pos"]>=len(site): return out({"choices":[{"message":{"content":"Selesai"},"finish_reason":"stop"}]})
        first=state["pos"]==0; part=site[max(0,state["pos"]-(0 if first else 40)):state["pos"]+CH]; state["pos"]+=CH; last=state["pos"]>=len(site)
        if m=="wf": nm="write_files"; a={"files":[{"path":"index.html","content":part,**({} if first else {"append":True})}]}
        else:
            nm="canvas"; cid=next(iter(run["canvases"]),""); a={"action":"create","title":"Kopi","type":"html","content":part} if first else {"action":"append","id":cid,"content":part}
        if not last and nm=="canvas": a=dict([(k,v) for k,v in a.items() if k!="content"]+[("content",part)])
        if nm=="write_files" and not first: a={"files":[{"path":"index.html","append":True,"content":part}]}
        raw=json.dumps(a)
        if not last: raw=raw[:raw.rindex('"')]
        out({"choices":[{"message":{"content":"","tool_calls":[{"id":f"c{state['n']}","type":"function","function":{"name":nm,"arguments":raw}}]},"finish_reason":"stop" if last else "length"}]})
srv=http.server.ThreadingHTTPServer(("127.0.0.1",0),H); threading.Thread(target=srv.serve_forever,daemon=True).start()
def mk():
    return {"id":"t%d"%time.time(),"session_id":"s1","workspace":"ws1","usage":{"prompt":0,"completion":0},"steps":[],"rev":0,"text":"","status":"running","unlimited":True,"approval_mode":"auto","verify":"off",
     "endpoints":[{"base_url":f"http://127.0.0.1:{srv.server_port}","api_key":"k","model":"zz-unknown","max_output":16384,"max_tokens":8000}],"agents":[],"skills":[],"canvases":{}}
for mode in ("wf","canvas","bad"):
    state.update(n=0,pos=0,mode=mode); run=mk(); s.SHELL_OFF=1
    r=s.agent_loop(run,{"name":"A","system":"x","_lean":True},[{"role":"user","content":"buat"}],0,None)
    print(mode,state["n"],repr(r)[:90],[x["title"] for x in run["steps"]][:9])
    if mode=="wf": assert (s.ws_path("ws1")/"index.html").read_text()==site
    if mode=="canvas":
        c=list(run["canvases"].values()); assert len(c)==1 and c[0]["content"]==site,(len(c),len(c[0]["content"]),len(site))
        print(s.canvas_op(run,{"action":"read","id":c[0]["id"],"start_line":3,"end_line":4}))
        assert "tampil" in s.canvas_op(run,{"action":"create","title":"Kopi v2","type":"html","content":"baru"}) and len(run["canvases"])==1
print("last body size",len(json.dumps(state["bodies"][-1])))
