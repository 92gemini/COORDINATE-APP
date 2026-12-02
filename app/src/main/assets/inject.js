// Aggiunto dall'app Android: download nel telefono e invio diretto al GPS Garmin
(function () {
  if (window.__gpsInit || !window.AndroidGPS) return;
  window.__gpsInit = true;
  var A = window.AndroidGPS;

  // i pulsanti "⬇ GPX / KML" della pagina creano un link blob: lo intercetto e passo il file all'app
  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download && this.href && this.href.indexOf('blob:') === 0) {
      var name = this.download, toGps = window.__toGps;
      window.__toGps = false;
      fetch(this.href).then(function (r) { return r.text(); }).then(function (t) {
        if (toGps) A.sendToGps(name, t); else A.saveFile(name, t);
      });
      return;
    }
    return origClick.call(this);
  };

  // "Condividi" del browser non funziona dentro l'app
  var sh = document.getElementById('share');
  if (sh) sh.style.setProperty('display', 'none', 'important');
  document.querySelectorAll('#outCard .hint').forEach(function (h) { if (h.textContent.indexOf('Condividi') >= 0) h.textContent = 'I file scaricati finiscono in Download/Coordinate sul telefono.'; });

  var out = document.getElementById('outCard');
  if (!out) return;
  var box = document.createElement('section');
  box.className = 'card';
  box.id = 'gpsCard';
  box.innerHTML = '<h2>GPS Garmin</h2>' +
    '<div id="gpsSt" class="msg">…</div>' +
    '<div class="row"><button class="pri" id="toGps">📲 Invia GPX al GPS</button><button id="pickGps">Scegli GPS</button></div>' +
    '<p class="hint">Collega il GPS col cavetto OTG: il GPX viene copiato in Garmin/GPX. Se il GPS non è collegato il file resta in attesa e lo copio appena lo attacchi.</p>';
  out.parentNode.insertBefore(box, out.nextSibling);

  document.getElementById('toGps').onclick = function () {
    window.__toGps = true;
    document.getElementById('dlGpx').click();
    setTimeout(function () { window.__toGps = false; }, 800);
  };
  document.getElementById('pickGps').onclick = function () { A.pickGps(); };

  window.__gps = function (s) {
    var e = document.getElementById('gpsSt');
    if (!e) return;
    var t;
    if (!s.tree) t = '⚪ Nessun GPS memorizzato: collegalo e premi "Scegli GPS"';
    else if (s.connected) t = '🟢 GPS collegato' + (s.name ? ' (' + s.name + ')' : '');
    else t = '⚪ GPS non collegato';
    if (s.pending) t += ' · ⏳ ' + s.pending + (s.pending == 1 ? ' file in attesa' : ' file in attesa');
    e.textContent = t;
  };
  try { window.__gps(JSON.parse(A.status())); } catch (err) { }
})();
