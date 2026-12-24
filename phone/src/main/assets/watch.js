// Runs in every frame before the page's own scripts. Tells the app what kind of answer a request got: many playlists have an
// address that does not show it. The page's requests and answers stay as they are.
(function () {
  if (!window.streamcast || window.streamcast.watching) return;
  window.streamcast.watching = true;
  var media = /mpegurl|dash\+xml|^(video|audio)\//i;
  var maybe = /^(text\/(?!html|javascript)[^;]*|application\/octet-stream|binary\/octet-stream|application\/text)?(;|$)/i;

  function tell(asked, type, head) {
    try {
      window.streamcast.postMessage(JSON.stringify({asked: new URL(asked, document.baseURI).href, type: type || '', head: head || ''}));
    } catch (e) { /* no address */ }
  }

  function inside(text) {
    if (typeof text !== 'string' || text.slice(0, 10).indexOf('#EXTM3U') < 0) return '';
    return text.indexOf('#EXT-X-STREAM-INF') >= 0 ? 'master' : 'media';
  }

  function small(length) { return length !== null && +length < 2000000; }

  var fetched = window.fetch;
  if (fetched) {
    window.fetch = function (what) {
      var asked = what && what.url ? what.url : String(what);
      var answer = fetched.apply(this, arguments);
      answer.then(function (r) {
        var type = r.headers.get('content-type') || '';
        if (/mpegurl/i.test(type) || /\.m3u8?($|\?)/i.test(asked) || (maybe.test(type) && small(r.headers.get('content-length')))) {
          r.clone().text().then(function (text) {
            var head = inside(text);
            if (head || media.test(type)) tell(asked, type, head);
          }, function () {});
        } else if (media.test(type)) {
          tell(asked, type);
        }
      }, function () {});
      return answer;
    };
  }

  var open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (method, url) {
    var asked = String(url);
    this.addEventListener('load', function () {
      try {
        var type = this.getResponseHeader('content-type') || '';
        var head = this.responseType === '' || this.responseType === 'text' ? inside(this.responseText)
          : this.responseType === 'arraybuffer' && this.response && this.response.byteLength < 2000000 ? inside(new TextDecoder().decode(this.response)) : '';
        if (head || media.test(type)) tell(asked, type, head);
      } catch (e) { /* not ours to break */ }
    });
    return open.apply(this, arguments);
  };

  // Once it is on the TV, the phone's own picture and sound stop. The app can only reach frames that have written to it.
  // Many players start again by themselves, so it stays that way until somebody touches the page, in whatever frame. One that never
  // gives up is muted.
  var held = 0, muted = [];
  window.streamcast.onmessage = function (e) {
    held = e.data === 'pause' ? 1 : 0;
    if (held) document.querySelectorAll('video,audio').forEach(function (v) {
      if (isFinite(v.duration) && v.currentTime > 0) window.streamcast.postMessage(JSON.stringify({at: v.currentTime, of: v.duration}));
      v.pause();
    });
    else muted.splice(0).forEach(function (v) { v.muted = false; });
  };
  // A tap on a link that one can see. What opens a window without one, or from a link that lies over everything, was not asked for.
  window.addEventListener('click', function (e) {
    var a = e.isTrusted && e.target.closest && e.target.closest('a[href]');
    if (!a) return;
    var r = a.getBoundingClientRect(), look = getComputedStyle(a);
    var seen = ((a.innerText || '').trim() || a.querySelector('img,svg,picture')) && look.opacity > 0.1 && r.width * r.height < innerWidth * innerHeight * 0.6;
    if (seen) window.streamcast.postMessage(JSON.stringify({link: a.href}));
  }, true);
  window.addEventListener('pointerdown', function (e) { if (e.isTrusted) window.streamcast.postMessage('{"touched":true}'); }, true);
  document.addEventListener('play', function (e) {
    window.streamcast.postMessage('{}');
    var v = e.target;
    if (!held) return;
    if (held++ < 200) v.pause();
    else if (!v.muted) { v.muted = true; muted.push(v); }
  }, true);

  document.addEventListener('error', function (e) {
    var v = e.target, error = v && v.error;
    if (error) window.streamcast.postMessage(JSON.stringify({trouble: 'video error ' + error.code}));
  }, true);
  document.addEventListener('encrypted', function () { window.streamcast.postMessage('{"trouble":"protected"}'); }, true);

  // What the page says about the source that the browser has chosen.
  function said(v, src) {
    var type = '';
    v.querySelectorAll('source[src]').forEach(function (s) { if (s.src === src) type = s.type; });
    return type;
  }

  // A video tag with a plain link.
  document.addEventListener('loadedmetadata', function (e) {
    var src = e.target && e.target.currentSrc;
    if (src && /^https?:/i.test(src)) tell(src, said(e.target, src) || 'video/unknown');
  }, true);

  // A video tag names its stream before it asks for it, often only when somebody presses play.
  var named = {}, files = 0;
  function name(src, type, tag) {
    var list = /\.(m3u8?|mpd)($|\?)/i.test(src) || /mpegurl|dash\+xml/i.test(type);
    if (!/^https?:/i.test(src) || (named[src] = (named[src] || 0) + 1) > 3) return;
    // Small ones, and more than a few, are previews.
    if (!list && (tag.getBoundingClientRect().width < 200 || named[src] === 1 && ++files > 4)) { named[src] = 9; return; }
    window.streamcast.postMessage(JSON.stringify({named: src, type: type || '', page: location.href}));
  }
  setInterval(function () {
    document.querySelectorAll('video').forEach(function (v) {
      if (v.currentSrc || v.src) name(v.currentSrc || v.src, said(v, v.currentSrc || v.src), v);
      else v.querySelectorAll('source[src]').forEach(function (s) { name(s.src, s.type, v); });
    });
  }, 1200);
})();
