// Runs inside YouTube's player frame before YouTube's own scripts.
(function () {
  'use strict';
  var AD_KEYS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams'];

  // 1. Remove the ad schedule from the player data, so no ad is ever queued.
  function prune(data) {
    if (data && typeof data === 'object') {
      [data, data.playerResponse].forEach(function (o) {
        if (o) AD_KEYS.forEach(function (k) { delete o[k]; });
      });
    }
    return data;
  }

  var parse = JSON.parse;
  JSON.parse = function () { return prune(parse.apply(this, arguments)); };

  if (window.Response) {
    var json = Response.prototype.json;
    Response.prototype.json = function () { return json.apply(this, arguments).then(prune); };
  }

  var initial;
  Object.defineProperty(window, 'ytInitialPlayerResponse', {
    configurable: true,
    get: function () { return initial; },
    set: function (v) { initial = prune(v); }
  });

  // 2. If an ad starts anyway, mute it, jump to its end and press Skip.
  var mutedBefore = null;
  setInterval(function () {
    var player = document.querySelector('.html5-video-player');
    var video = player && player.querySelector('video');
    if (!video) return;
    if (player.classList.contains('ad-showing')) {
      if (mutedBefore === null) mutedBefore = video.muted;
      video.muted = true;
      if (isFinite(video.duration) && video.duration > 0) video.currentTime = video.duration;
      var skip = player.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
      if (skip) skip.click();
    } else if (mutedBefore !== null) {
      video.muted = mutedBefore;
      mutedBefore = null;
    }
  }, 250);
})();
