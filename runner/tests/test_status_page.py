"""Isolated renderer tests; no Docker/systemd side effects."""
import ast
import html
from pathlib import Path
import tempfile
import time
import unittest

SOURCE = Path(__file__).resolve().parents[1] / 'server.py'

def renderer(snapshot, history, names=(), domain='example.test'):
    tree = ast.parse(SOURCE.read_text())
    function = next(n for n in tree.body if isinstance(n, ast.FunctionDef) and n.name == 'status_page')
    temp = tempfile.TemporaryDirectory()
    for name in names:
        (Path(temp.name) / name).mkdir()
    env = dict(_html=html, time=time, _started_at=time.time()-3600, STATUS_FILE=None,
               PREVIEW_DIR=Path(temp.name), SITES_DOMAIN=domain, public_url=lambda:'https://runner.example.test',
               load_json=lambda *_:history, _status_snapshot=lambda:snapshot)
    exec(compile(ast.Module(body=[function], type_ignores=[]), str(SOURCE), 'exec'), env)
    result = env['status_page']()
    temp.cleanup()
    return result

class StatusTests(unittest.TestCase):
    def test_healthy_links_refresh(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data, [data], ['alpha'])
        for text in ['Semua berjalan normal','100.0%', "content='60'", 'href="https://alpha.example.test"', 'Terpublikasi']:
            self.assertIn(text,page)
    def test_outage_and_unknown(self):
        data = {'t':int(time.time()), 'tunnel':False, 'services':{'worker':'exited'}}
        page = renderer(data, [])
        for text in ['Ada gangguan','exited · uptime 24 jam','>–<','Belum ada website']:
            self.assertIn(text,page)
    def test_escaping_and_fallback(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{'<script>':'running'}}
        page = renderer(data, [data], ['a&b'], domain='')
        self.assertNotIn('<script>',page)
        self.assertIn('&lt;script&gt;',page)
        self.assertIn('href="https://runner.example.test/p/a&amp;b/"',page)
    def test_history_window(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data,[dict(data,tunnel=False)]*288+[data]*288)
        self.assertIn('100.0%',page)

if __name__ == '__main__':
    unittest.main()
