// The page's own player: a script that asks for the playlist and the segments itself, as most sites have one.
function play(mode, link) {
  var video = document.getElementById('v'), status = document.getElementById('s');
  function say(text) { status.textContent = text; }
  function get(url, how) {
    return fetch(url, {credentials: 'include'}).then(function (r) {
      if (!r.ok) throw new Error('Refused: ' + r.status);
      return r[how]();
    });
  }
  function wait(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }
  function links(text, base) {
    return text.split('\n').filter(function (l) { return l && l[0] !== '#'; }).map(function (l) { return new URL(l, base).href; });
  }
  if (mode === 'file' || mode === 'tag' || mode === 'bare') { video.src = link; return; }
  if (mode === 'dash' || mode.indexOf('choice') === 0) { get(link, 'text').then(function () { say('Manifest loaded'); }, function (e) { say(e.message); }); return; }

  var buffer = null, seen = {};
  function append(bytes) {
    return new Promise(function (done, fail) {
      buffer.addEventListener('updateend', done, {once: true});
      buffer.addEventListener('error', fail, {once: true});
      buffer.appendBuffer(bytes);
    });
  }
  async function loop(list) {
    for (;;) {
      var text = await get(list, 'text'), all = links(text, list);
      var key = /#EXT-X-KEY.*URI="([^"]+)"/.exec(text), map = /#EXT-X-MAP:URI="([^"]+)"/.exec(text);
      if (key && !seen.key) { seen.key = true; await get(new URL(key[1], list).href, 'arrayBuffer'); }
      if (map && !buffer) {
        var source = new MediaSource();
        video.src = URL.createObjectURL(source);
        await new Promise(function (r) { source.addEventListener('sourceopen', r, {once: true}); });
        buffer = source.addSourceBuffer('video/mp4; codecs="avc1.4d401e,mp4a.40.2"');
        buffer.mode = 'sequence';
        await append(await get(new URL(map[1], list).href, 'arrayBuffer'));
      }
      for (var i = Math.max(0, mode === 'vod' ? 0 : all.length - 3); i < all.length; i++) {
        if (seen[all[i]]) continue;
        seen[all[i]] = true;
        var bytes = await get(all[i], 'arrayBuffer');
        if (buffer) await append(bytes); else video.poster = '';
        say('Segment ' + all[i].split('/').pop());
        if (video.paused) video.play().catch(function () {});
      }
      if (text.indexOf('#EXT-X-ENDLIST') >= 0) return;
      await wait(1000);
    }
  }
  get(link, 'text').then(function (text) { return loop(links(text, link)[0]); }).catch(function (e) { say(e.message || String(e)); });
}
