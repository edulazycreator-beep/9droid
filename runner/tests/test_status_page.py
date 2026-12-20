"""Isolated renderer tests; no Docker/systemd side effects."""
import ast
import calendar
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
        for text in ['Semua berjalan normal', '100.0%', 'href="https://alpha.example.test"', 'Terpublikasi',
                     'id="updated"', 'Sampel tiap 5 menit', 'Ringkasan']:
            self.assertIn(text, page)
    def test_auto_refresh_without_meta_refresh(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data, [data], ['alpha'])
        self.assertIn('<noscript><meta http-equiv="refresh" content="60"></noscript>', page)
        self.assertEqual(page.count('http-equiv="refresh"'), 1)
        self.assertIn('setInterval(refresh, 60000)', page)
        self.assertIn("cur.replaceWith(fresh)", page)
    def test_theme_toggle_and_light_tokens(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data, [data])
        for text in ['id="theme-btn"', 'html[data-theme="light"]', "localStorage.getItem('9d-theme')",
                     "localStorage.setItem('9d-theme', next)", "aria-pressed"]:
            self.assertIn(text, page)
        self.assertIn('Space Grotesk', page)
    def test_no_slop_markers(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data, [data], ['alpha'])
        for text in ['System overview', 'MONITOR AKTIF', 'box-shadow', 'radial-gradient', '\u2014']:
            self.assertNotIn(text, page)
    def test_single_arrow_per_website(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data, [data], ['alpha', 'beta', 'gamma'])
        self.assertEqual(page.count('\u2197'), 3)
        self.assertNotIn('site-icon', page)
        self.assertNotIn('>Terpublikasi<', page)
    def test_indonesian_date(self):
        stamp = calendar.timegm((2026, 12, 20, 2, 15, 0))
        data = {'t':stamp, 'tunnel':True, 'services':{}}
        page = renderer(data, [data])
        self.assertIn('Diperbarui 20 Des 2026 \u00b7 02:15 UTC', page)
    def test_outage_and_unknown(self):
        data = {'t':int(time.time()), 'tunnel':False, 'services':{'worker':'exited'}}
        page = renderer(data, [])
        for text in ['Ada gangguan', 'exited \u00b7 uptime 24 jam', '>\u2013<', 'Belum ada website', 'class="overall error"']:
            self.assertIn(text, page)
    def test_escaping_and_fallback(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{'<script>alert(1)</script>':'running'}}
        page = renderer(data, [data], ['a&b'], domain='')
        self.assertNotIn('<script>alert(1)</script>', page)
        self.assertIn('&lt;script&gt;alert(1)&lt;/script&gt;', page)
        self.assertIn('href="https://runner.example.test/p/a&amp;b/"', page)
    def test_history_window(self):
        data = {'t':int(time.time()), 'tunnel':True, 'services':{}}
        page = renderer(data,[dict(data,tunnel=False)]*288+[data]*288)
        self.assertIn('100.0%',page)

if __name__ == '__main__':
    unittest.main()
