(function(){
  var REPO = 'https://api.github.com/repos/edulazycreator-beep/9droid/releases';
  var HDR = {headers: {Accept: 'application/vnd.github+json'}};
  var BULAN = ['Januari','Februari','Maret','April','Mei','Juni','Juli','Agustus','September','Oktober','November','Desember'];
  function isoTanggal(iso){
    var d = new Date(iso);
    if (isNaN(d.getTime())) return '';
    return d.getUTCDate() + ' ' + BULAN[d.getUTCMonth()] + ' ' + d.getUTCFullYear();
  }
  function ukuran(b){ return (b / 1000000).toFixed(2).replace('.', ',') + ' MB'; }
  function bulat(b){ return Math.round(b / 1000000) + ' MB'; }
  function esc(s){
    return String(s).replace(/[&<>"]/g, function(c){
      return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c];
    });
  }
  function apkDari(rel){
    var as = rel.assets || [];
    return as.filter(function(a){ return a.name === '9droid.apk'; })[0] || as[0];
  }
  function pasang(rel){
    var ver = (rel.tag_name || '').replace(/^v/, '');
    var apk = apkDari(rel);
    if (!ver || !apk) return;
    var tgl = isoTanggal(rel.published_at);
    var n = {
      ver: ver,
      size: ukuran(apk.size),
      mb: bulat(apk.size),
      line: 'v' + ver + ' · ' + tgl + ' · ' + ukuran(apk.size),
      'line-2': 'Versi ' + ver + ' · ' + tgl + ' · Android 8.0+'
    };
    Object.keys(n).forEach(function(k){
      var els = document.querySelectorAll('[data-rel="' + k + '"]');
      for (var i = 0; i < els.length; i++) els[i].textContent = n[k];
    });
    var ld = document.querySelector('script[type="application/ld+json"]');
    if (ld){
      try {
        var j = JSON.parse(ld.textContent);
        j.softwareVersion = ver;
        j.fileSize = ukuran(apk.size);
        j.datePublished = rel.published_at;
        ld.textContent = JSON.stringify(j);
      } catch(e){}
    }
    var a = document.querySelectorAll('a[data-apk]');
    for (var k = 0; k < a.length; k++) a[k].setAttribute('href', apk.browser_download_url || a[k].getAttribute('href'));
  }
  function daftar(rels){
    var ol = document.querySelector('[data-releases]');
    if (!ol || !rels || !rels.length) return;
    var html = '';
    rels.forEach(function(rel, i){
      var ver = (rel.tag_name || '').replace(/^v/, '');
      if (!ver) return;
      var as = (rel.assets || []).slice().sort(function(a, b){ return a.name < b.name ? -1 : a.name > b.name ? 1 : 0; });
      var utama = as.filter(function(a){ return a.name === '9droid.apk'; })[0];
      var lain = as.filter(function(a){ return a.name !== '9droid.apk'; });
      var body = String(rel.body || '').trim().split('\n')[0] || ('Rilis ' + ver);
      var cta = '';
      if (utama){
        cta += '<a class="btn btn-primary btn-sm" href="' + esc(utama.browser_download_url) + '"><svg aria-hidden="true"><use href="#i-dl"/></svg>' + esc(utama.name) + ' · ' + ukuran(utama.size) + '</a>';
      }
      lain.forEach(function(a){
        var label = a.name.replace(/^9droid-?/, '').replace(/\.apk$/, '');
        if (/32bit/i.test(label)) label = '32-bit';
        cta += '<a class="btn btn-ghost btn-sm" href="' + esc(a.browser_download_url) + '">Versi ' + esc(label) + ' · ' + ukuran(a.size) + '</a>';
      });
      cta += '<a class="btn btn-ghost btn-sm" href="' + esc(rel.html_url) + '">Catatan di GitHub</a>';
      var sha = as.filter(function(a){ return a.digest; }).map(function(a){
        return '<div class="sha"><span>' + esc(a.name) + '</span><code>' + esc(String(a.digest).replace(/^sha256:/, '')) + '</code></div>';
      }).join('');
      html += '<li class="rel"><div class="rel-top"><h2 class="rel-v">v' + esc(ver) + (i === 0 ? ' <span class="chip">Terbaru</span>' : '') + '</h2><p class="rel-d">' + esc(isoTanggal(rel.published_at)) + '</p></div><div class="rel-body"><p>' + esc(body) + '</p></div><div class="cta-row">' + cta + '</div>' + (sha ? '<details class="sum"><summary>Checksum SHA-256</summary><div class="sum-b">' + sha + '</div></details>' : '') + '</li>';
    });
    if (html) ol.innerHTML = html;
  }
  if (!window.fetch) return;
  if (document.querySelector('[data-releases]')){
    fetch(REPO + '?per_page=10', HDR)
      .then(function(r){ return r.ok ? r.json() : null; })
      .then(function(d){ if (d && d.length) daftar(d); })
      .catch(function(){});
  } else {
    fetch(REPO + '/latest', HDR)
      .then(function(r){ return r.ok ? r.json() : null; })
      .then(function(d){ if (d && d.tag_name) pasang(d); })
      .catch(function(){});
  }
})();
