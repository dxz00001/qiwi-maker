// Modelos de teste gerados por código (sem arquivos de terceiros): STL binário.

/** Escreve triângulos [[ax,ay,az],[bx,by,bz],[cx,cy,cz]] como STL binário. */
export function binaryStl(tris, name = 'qiwi') {
    const buf = Buffer.alloc(84 + tris.length * 50);
    buf.write(name.padEnd(80, ' ').slice(0, 80), 0, 'ascii');
    buf.writeUInt32LE(tris.length, 80);
    let o = 84;
    for (const [a, b, c] of tris) {
        const u = [b[0] - a[0], b[1] - a[1], b[2] - a[2]], v = [c[0] - a[0], c[1] - a[1], c[2] - a[2]];
        const n = [u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]];
        const l = Math.hypot(...n) || 1;
        for (const x of [...n.map(x => x / l), ...a, ...b, ...c]) { buf.writeFloatLE(x, o); o += 4; }
        buf.writeUInt16LE(0, o); o += 2;
    }
    return buf;
}

/** Prisma: polígono simples no plano XZ (anti-horário visto de -Y) extrudado de y0 a y1. */
function extrudeXZ(poly, y0, y1) {
    const tris = [];
    const n = poly.length;
    // tampas por "ear clipping"
    const idx = poly.map((_, i) => i);
    const area2 = (a, b, c) => (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    const inside = (p, a, b, c) => area2(a, b, p) >= 0 && area2(b, c, p) >= 0 && area2(c, a, p) >= 0;
    const caps = [];
    let guard = 0;
    while (idx.length > 3 && guard++ < 1000) {
        for (let i = 0; i < idx.length; i++) {
            const ia = idx[(i + idx.length - 1) % idx.length], ib = idx[i], ic = idx[(i + 1) % idx.length];
            const a = poly[ia], b = poly[ib], c = poly[ic];
            if (area2(a, b, c) <= 0) continue;
            if (idx.some(j => j !== ia && j !== ib && j !== ic && inside(poly[j], a, b, c))) continue;
            caps.push([ia, ib, ic]); idx.splice(i, 1); break;
        }
    }
    caps.push([idx[0], idx[1], idx[2]]);
    const P = (i, y) => [poly[i][0], y, poly[i][1]];
    for (const [a, b, c] of caps) {
        tris.push([P(a, y0), P(b, y0), P(c, y0)]);      // face -Y
        tris.push([P(a, y1), P(c, y1), P(b, y1)]);      // face +Y
    }
    for (let i = 0; i < n; i++) {
        const j = (i + 1) % n;
        tris.push([P(i, y0), P(j, y1), P(j, y0)]);
        tris.push([P(i, y0), P(i, y1), P(j, y1)]);
    }
    return tris;
}

/** Cubo de 20 mm. */
export function cube20() {
    return binaryStl(extrudeXZ([[0, 0], [20, 0], [20, 20], [0, 20]], 0, 20), 'qiwi cube 20mm');
}

/** "T": coluna 10 × 10 × 20 mm com travessa de 50 × 10 × 6 mm no topo (saliências de 20 mm dos dois lados). */
export function overhangT() {
    const poly = [[20, 0], [30, 0], [30, 20], [50, 20], [50, 26], [0, 26], [0, 20], [20, 20]];
    return binaryStl(extrudeXZ(poly, 0, 10), 'qiwi overhang T');
}

/** Cubo de 20 mm deslocado (x 300, y -40, z 50): a ponte precisa apoiá-lo na mesa e centralizar. */
export function cubeOffset() {
    const buf = cube20();
    const n = buf.readUInt32LE(80);
    for (let t = 0; t < n; t++) for (let v = 0; v < 3; v++) {
        const o = 84 + t * 50 + 12 + v * 12;
        buf.writeFloatLE(buf.readFloatLE(o) + 300, o);
        buf.writeFloatLE(buf.readFloatLE(o + 4) - 40, o + 4);
        buf.writeFloatLE(buf.readFloatLE(o + 8) + 50, o + 8);
    }
    return buf;
}

/** Peça grande demais para a mesa (300 × 20 × 20 mm): a ponte deve recusar com too_big. */
export function tooBig() {
    const buf = cube20();
    const n = buf.readUInt32LE(80);
    for (let t = 0; t < n; t++) for (let v = 0; v < 3; v++) {
        const o = 84 + t * 50 + 12 + v * 12;
        buf.writeFloatLE(buf.readFloatLE(o) * 15, o);
    }
    return buf;
}

/** Esfera UV densa (raio 40 mm, ~2·seg·(seg/2) triângulos) para teste de carga; não entra nos casos padrão. */
export function sphere(seg = 320) {
    const r = 40, tris = [];
    const P = (i, j) => {
        const th = Math.PI * i / (seg / 2), ph = 2 * Math.PI * j / seg;
        return [r * Math.sin(th) * Math.cos(ph), r * Math.sin(th) * Math.sin(ph), r + r * Math.cos(th)];
    };
    for (let i = 0; i < seg / 2; i++) for (let j = 0; j < seg; j++) {
        const a = P(i, j), b = P(i + 1, j), c = P(i + 1, j + 1), d = P(i, j + 1);
        if (i > 0) tris.push([a, b, d]);
        if (i < seg / 2 - 1) tris.push([d, b, c]);
    }
    return binaryStl(tris, 'qiwi sphere');
}
