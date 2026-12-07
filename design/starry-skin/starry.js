// 星空皮肤 · 设计稿星点（固定种子，保证每次渲染一致）
(function () {
  var LIGHT = /[?&]light\b/.test(location.search);
  if (LIGHT) document.documentElement.classList.add('light');
  if (/[?&]still\b/.test(location.search)) document.documentElement.classList.add('still');

  function mulberry32(a) {
    return function () {
      a |= 0; a = (a + 0x6D2B79F5) | 0;
      var t = Math.imul(a ^ (a >>> 15), 1 | a);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }

  function fill(el, seed) {
    var rnd = mulberry32(seed);
    var W = 390, H = 844;
    var frag = document.createDocumentFragment();
    var N = LIGHT ? 260 : 360;
    // 银河带：斜向 -20°，中心大致在 (0.55W, 0.24H)
    var ang = -20 * Math.PI / 180;
    for (var i = 0; i < N; i++) {
      var x, y;
      if (rnd() < 0.6) {
        var u = (rnd() - 0.5) * 560;          // 沿带方向
        var v = (rnd() - 0.5) * 170;          // 垂直方向，窄
        if (rnd() < 0.6) v *= 0.4;            // 往带心收拢
        x = W * 0.55 + u * Math.cos(ang) - v * Math.sin(ang);
        y = H * 0.24 + u * Math.sin(ang) + v * Math.cos(ang);
      } else if (LIGHT) {
        // 浅色版：星点只留在上半张，越往下越稀
        x = rnd() * W;
        y = Math.pow(rnd(), 1.9) * H * 0.66;
      } else {
        x = rnd() * W;
        y = rnd() * H;
      }
      if (x < 0 || x > W || y < 0 || y > H) continue;
      var r = rnd();
      var cls = r < 0.56 ? 's1' : r < 0.82 ? 's2' : r < 0.95 ? 's3' : 's4';
      var tint = rnd();
      if (tint < 0.10) cls += ' warm';
      else if (tint < 0.30) cls += ' cool';
      var s = document.createElement('span');
      s.className = 'star ' + cls;
      s.style.left = x.toFixed(1) + 'px';
      s.style.top = y.toFixed(1) + 'px';
      var o = cls.indexOf('s1') === 0 ? (0.34 + rnd() * 0.46) : 1;
      if (LIGHT) o *= Math.max(0.30, 1 - y / (H * 0.80));   // 往下渐隐
      s.style.opacity = o.toFixed(2);
      frag.appendChild(s);
    }
    el.appendChild(frag);
  }

  document.querySelectorAll('.stars').forEach(function (el, i) {
    fill(el, 20261204 + i * 7);
  });
})();
