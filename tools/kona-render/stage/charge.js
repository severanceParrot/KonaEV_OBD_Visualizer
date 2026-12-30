// after setup.js and doors.js: the charging hero (current runs along the cable, through the car and into the cells) and the door stations
(() => {
  const { T, s } = window, dot = (() => { const c = document.createElement('canvas'); c.width = c.height = 64; const g = c.getContext('2d'), q = g.createRadialGradient(32, 32, 0, 32, 32, 32); q.addColorStop(0, '#fff'); q.addColorStop(.25, 'rgba(190,255,225,.9)'); q.addColorStop(.55, 'rgba(46,229,157,.35)'); q.addColorStop(1, 'rgba(46,229,157,0)'); g.fillStyle = q; g.fillRect(0, 0, 64, 64); return new T.CanvasTexture(c); })();
  const line = new T.CatmullRomCurve3([[.77, .84, -1.365], [.66, .78, -1.36], [.5, .55, -1.3], [.28, .36, -1.25], [.1, .3, -1.0]].map((p) => new T.Vector3(...p)));
  const bus = new T.Mesh(new T.TubeGeometry(line, 60, .022, 10), new T.MeshBasicMaterial({ color: 0x2ee59d, transparent: true, opacity: 0, depthTest: false })); bus.renderOrder = 8; s.add(bus);
  const N = 7, M = 3, sp = [...Array(N + M)].map(() => { const m = new T.Sprite(new T.SpriteMaterial({ map: dot, blending: T.AdditiveBlending, transparent: true, depthTest: false })); m.renderOrder = 9; s.add(m); return m; });
  const old = window.frame, D = Math.PI / 180;
  A2.charge = { az: 128, el: 19, d: 9.4, t: [.12, .5, -.42], fov: 26, a: [0x2ee59d, 60], b: [0x39e6c0, 46], g: [0x2ee59d, .62], x: .86 };
  A2.doors = { az: -38, el: 27, d: 10.6, t: [0, .72, 0], fov: 26, a: [0x8fb4ff, 30], b: [0xfff0dd, 20], g: [0x8fa3bd, .3], x: 0 };
  A2.boot = { az: -146, el: 20, d: 10.6, t: [0, .76, 0], fov: 26, a: [0x8fb4ff, 30], b: [0xfff0dd, 20], g: [0x8fa3bd, .3], x: 0 };
  window.frame2 = (from, to, t, o = {}) => {
    const on = to === 'charge' ? t : 0, p = o.p || 0; bus.material.opacity = on * .5;
    sp.forEach((m, i) => { const cab = i < N, u = cab ? 1 - (i + p) / N : (i - N + p) / M, v = cab ? cable2.getPointAt(Math.max(0, u * .8)) : line.getPointAt(u); m.position.copy(v); m.scale.setScalar(cab ? .3 : .26); m.material.opacity = on * (cab ? Math.min(1, (1 - u) * 4) : 1); });
    window.cellMode = on ? (i) => { const r = Math.floor(i / 6), lit = r < 9 ? 1 : r === 9 ? .5 + .5 * Math.sin(p * 6.283) : .05; const w = Math.max(0, Math.cos((r / 5 - p) * 6.283)) ** 4; return on * lit * (.42 + (r < 9 ? 1.5 * w : 0)); } : null;
    old(from, to, t, o);
  };
})();
