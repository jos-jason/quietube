// Runs only in the Android WebView's YouTube embed, not on the public website.
(function () {
  'use strict';
  if (window === window.top || !location.pathname.startsWith('/embed/')) return;
  var bridge = window.QuietTubePlayback;
  if (!bridge) return;

  var lastPlaying = false;
  var pageActive = true;
  function report(playing) {
    // Repeat active reports so the Activity can recover after a resume and
    // release the screen if this frame goes away without a pause event.
    if (playing || lastPlaying) bridge.postMessage(playing ? 'playing' : 'idle');
    lastPlaying = playing;
  }

  function update() {
    var video = document.querySelector('.html5-main-video') || document.querySelector('video');
    report(pageActive && !!video && !video.paused && !video.ended && !video.error && video.readyState >= 3);
  }

  ['playing', 'pause', 'ended', 'waiting', 'emptied', 'error'].forEach(function (event) {
    document.addEventListener(event, function (e) {
      if (e.target.tagName === 'VIDEO') update();
    }, true);
  });
  window.addEventListener('pagehide', function () {
    pageActive = false;
    report(false);
  });
  window.addEventListener('pageshow', function () {
    pageActive = true;
    update();
  });
  // Keep reporting even if the WebView throttles timers in fullscreen.
  var lastTimeUpdate = -Infinity;
  document.addEventListener('timeupdate', function (e) {
    if (e.target.tagName !== 'VIDEO') return;
    var now = performance.now();
    if (now - lastTimeUpdate < 1500) return;
    lastTimeUpdate = now;
    update();
  }, true);
  window.setInterval(update, 1500);
})();
