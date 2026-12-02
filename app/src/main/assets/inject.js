// Aggiunto dall'app Android: download nel telefono e invio diretto al GPS Garmin
(function () {
  if (window.__gpsInit || !window.AndroidGPS) return;
  window.__gpsInit = true;
  var A = window.AndroidGPS;

  // i pulsanti "⬇ GPX / KML" della pagina creano un link blob: lo intercetto e passo il file all'app
  var shareBuf = null;

  // vero se ci sono punti pronti da esportare
  function hasPoints() {
    var oc = document.getElementById('outCard');
    return oc && !oc.classList.contains('hide');
  }
  function warnNoPoints() {
    var e = document.getElementById('gpsSt');
    if (e) e.textContent = '⚠ Prima leggi o inserisci le coordinate';
    setTimeout(function () { try { window.__gps(JSON.parse(A.status())); } catch (err) { } }, 3000);
  }
  function shareNow() {
    if (!hasPoints()) { warnNoPoints(); return; }
    shareBuf = [];
    document.getElementById('dlGpx').click();
    document.getElementById('dlKml').click();
    shareBuf = null;
  }
  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download && this.href && this.href.indexOf('blob:') === 0) {
      var name = this.download, toGps = window.__toGps, buf = shareBuf;
      window.__toGps = false;
      fetch(this.href).then(function (r) { return r.text(); }).then(function (t) {
        if (buf) {
          buf.push({ name: name, text: t });
          if (buf.length === 2) A.shareFiles(JSON.stringify(buf));
        } else if (toGps) A.sendToGps(name, t);
        else A.saveFile(name, t);
      });
      return;
    }
    return origClick.call(this);
  };

  // "Condividi": GPX + KML a WhatsApp, Telegram, ecc.
  var sh = document.getElementById('share');
  if (sh) {
    sh.classList.remove('hide');
    sh.style.removeProperty('display');
    sh.onclick = function () { shareNow(); };
  }
  document.querySelectorAll('#outCard .hint').forEach(function (h) { if (h.textContent.indexOf('Condividi') >= 0) h.textContent = '⬇ salva in Download/Coordinate · 📤 Condividi manda GPX e KML a WhatsApp, Telegram…'; });

  var out = document.getElementById('outCard');
  if (!out) return;
  var box = document.createElement('section');
  box.className = 'card';
  box.id = 'gpsCard';
  box.innerHTML = '<h2>Invia al GPS o condividi</h2>' +
    '<div id="gpsSt" class="msg">…</div>' +
    '<div class="row"><button class="pri" id="toGps">📲 Invia GPX al GPS</button><button class="pri" id="shareBtn2">📤 Condividi</button><button id="pickGps">Scegli GPS</button></div>' +
    '<p class="hint">Collega il GPS col cavetto OTG: il GPX viene copiato in Garmin/GPX. Se il GPS non è collegato il file resta in attesa e lo copio appena lo attacchi. Condividi manda GPX e KML a WhatsApp, Telegram…</p>';
  out.parentNode.insertBefore(box, out.nextSibling);

  document.getElementById('shareBtn2').onclick = function () { shareNow(); };
  document.getElementById('toGps').onclick = function () {
    if (!hasPoints()) { warnNoPoints(); return; }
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
