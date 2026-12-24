// Only in pages that nobody sees, in every frame: starts their videos, and presses the play button of those that wait for it. A press by
// a script opens no windows. Nothing is pressed that leads elsewhere or belongs to a form.
(function () {
  var no = /playlist|play ?store|google ?play|replay|play ?ground|trailer|share|close|download|subscribe|autoplay/i;
  var pressed = [], ticks = 0;

  // "bigPlayButton" and "vjs-big-play-button" are words; the "play" in "display" is none.
  function words(e) {
    return [e.id, e.getAttribute('class'), e.getAttribute('aria-label'), e.title].join(' ').replace(/([a-z])([A-Z])/g, '$1 $2').replace(/[-_]+/g, ' ');
  }

  function harmless(e) {
    var a = e.closest('a[href]');
    return !e.closest('form,nav,header,footer') && !(a && !/^(#|javascript:)/i.test(a.getAttribute('href'))) && !no.test(words(e));
  }

  function button() {
    var best = null, most = 0, all = [];
    document.querySelectorAll('button,a,div,span,img,svg,i,[role=button]').forEach(function (e) {
      var said = words(e), play = /(^| )play( |$)/i.test(said), player = /(^| )(player|video|poster)( |$)/i.test(said);
      if (!play && !player || pressed.indexOf(e) >= 0) return;
      var r = e.getBoundingClientRect(), size = r.width * r.height;
      if (r.width < 20 || r.height < 20 || getComputedStyle(e).visibility === 'hidden') return;
      if (!play && (r.width < 200 || r.height < 100 || r.height > innerHeight)) return;
      // The button itself before the box around it; of several, the largest.
      var score = (play ? 1e9 : 0) + size;
      if (!harmless(e)) return;
      all.push(e);
      if (score > most) { most = score; best = e; }
    });
    // Several of a kind are several channels.
    var twins = best ? all.filter(function (e) { return e.tagName === best.tagName && e.getAttribute('class') === best.getAttribute('class'); }).length : 0;
    return window.streamcastCareful && twins > 1 ? null : best;
  }

  window.streamcastButton = button;

  setInterval(function () {
    var videos = document.querySelectorAll('video'), going = false;
    videos.forEach(function (v) {
      v.muted = true;
      if (v.currentSrc || v.src || v.srcObject) going = true;
      if (v.paused) { var p = v.play(); if (p) p.catch(function () {}); }
    });
    if (++ticks < 2 || going || pressed.length > 2) return;
    var e = button();
    if (!e) return;
    pressed.push(e);
    if (window.streamcast) window.streamcast.postMessage('{"pressed":true}');
    var r = e.getBoundingClientRect(), at = {bubbles: true, cancelable: true, composed: true, view: window, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2};
    ['pointerdown', 'mousedown', 'pointerup', 'mouseup'].forEach(function (what) {
      e.dispatchEvent(new (what[0] === 'p' ? PointerEvent : MouseEvent)(what, at));
    });
    e.dispatchEvent(new MouseEvent('click', at));
  }, 1500);
})();
