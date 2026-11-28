import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { hash } from './md5.mjs';
import { rstrMD5, rstr2hex } from './vendor/blueimp-md5/md5.mjs';

const digest = bytes => createHash('md5').update(bytes).digest('hex');

// Independent oracle for the historical Kiri encoding: concatenate UTF-8 bytes
// of individual UTF-16 code units, rather than Unicode scalar values.
function legacyBytes(text) {
    const result = [];
    const units = Buffer.from(text.replaceAll('\r\n', '\n'), 'utf16le');
    for (let i = 0; i < units.length; i += 2) {
        const unit = units.readUInt16LE(i);
        if (unit < 128) result.push(unit);
        else if (unit < 2048) result.push(192 + Math.floor(unit / 64), 128 + unit % 64);
        else result.push(224 + Math.floor(unit / 4096), 128 + Math.floor(unit / 64) % 64, 128 + unit % 64);
    }
    return Buffer.from(result);
}

test('RFC 1321 vectors match published digests and Node crypto', () => {
    for (const [input, expected] of [
        ['', 'd41d8cd98f00b204e9800998ecf8427e'],
        ['a', '0cc175b9c0f1b6a831c399e269772661'],
        ['abc', '900150983cd24fb0d6963f7d28e17f72'],
        ['message digest', 'f96b697d7cb7938d525a2f31aaf161d0'],
        ['abcdefghijklmnopqrstuvwxyz', 'c3fcd3d76192e4007dfb496cca67e13b'],
        ['ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789', 'd174ab98d277d9f5a5611c2c9f419d9f'],
        ['1234567890'.repeat(8), '57edf4a22be3c955ac49da2e2107b67a'],
    ]) {
        assert.equal(hash(input), expected);
        assert.equal(hash(input), digest(input));
    }
});

test('raw primitive hashes every byte, including NUL and high bytes', () => {
    for (const size of [0, 1, 55, 56, 63, 64, 65, 127, 128, 256, 1024, 65536]) {
        const bytes = Buffer.from(Array.from({ length: size }, (_, i) => i & 255));
        assert.equal(rstr2hex(rstrMD5(bytes.toString('latin1'))), digest(bytes));
    }
});

test('hash preserves CRLF, BMP, astral and isolated surrogate caller behavior', () => {
    const inputs = ['\r\n', '\r', 'G1 X1\r\nG1 X2\n', 'peça, 日本語, Київ', '\0\u007f\u0080\u07ff\u0800\uffff', '🦜🚀', '\ud800', '\udc00', '\ud800A\udc00'];
    const allCodeUnits = Array.from({ length: 65536 }, (_, i) => String.fromCharCode(i)).join('');
    for (const input of [...inputs, allCodeUnits]) assert.equal(hash(input), digest(legacyBytes(input)));
    assert.equal(hash('G1 X1\r\n'), hash('G1 X1\n'));
    assert.notEqual(hash('🚀'), digest('🚀')); // explicit legacy CESU-8 contract
    assert.throws(() => hash(null), TypeError);
});

test('large G-code, padding boundaries and archive checksum format', () => {
    for (const size of [55, 56, 63, 64, 65, 119, 120, 127, 128, 129]) assert.equal(hash('a'.repeat(size)), digest('a'.repeat(size)));
    const gcode = '; QIWI local fixture\nG21\nG90\n' + 'G1 X100.123 Y75.6 E0.024\n'.repeat(25000);
    const metadata = { name: 'Metadata/plate_1.gcode.md5', data: hash(gcode) };
    assert.match(metadata.data, /^[0-9a-f]{32}$/);
    assert.equal(metadata.data, digest(gcode));
});

test('vendored adapted source is exactly the pinned reviewed MIT source', () => {
    const provenance = JSON.parse(readFileSync(new URL('./vendor/blueimp-md5/SOURCE.json', import.meta.url)));
    const source = readFileSync(new URL('./vendor/blueimp-md5/md5.mjs', import.meta.url));
    assert.equal(createHash('sha256').update(source).digest('hex'), provenance.adaptedSha256);
    assert.equal(provenance.version, '2.19.0');
    assert.equal(provenance.license, 'MIT');
});

test('the packaged archive caller invokes the licensed hash with identical results', () => {
    const engine = readFileSync(new URL('../../../android/app/src/main/assets/slicer-local/kiri/kiri-eng.js', import.meta.url), 'utf8');
    const caller = /name:"Metadata\/plate_1\.gcode\.md5",data:([\w$]+)\(\w+\)/.exec(engine);
    assert.ok(caller, 'the actual upstream archive checksum caller must remain present');
    // Isolate only the checksum's pure function closure from the shipped bundle.
    // Browser, printer, DOM and network startup code is never executed.
    const functions = new Map();
    const collect = name => {
        if (functions.has(name)) return;
        const start = engine.indexOf(`function ${name}(`);
        assert.ok(start >= 0, `missing checksum dependency ${name}`);
        const brace = engine.indexOf('{', start);
        let end = brace + 1;
        let depth = 1;
        while (depth && end < engine.length) {
            if (engine[end] === '{') depth++;
            else if (engine[end] === '}') depth--;
            end++;
        }
        const body = engine.slice(start, end);
        functions.set(name, body);
        for (const match of body.matchAll(/(?<![\w$.])([\w$]+)\(/g)) {
            const dependency = match[1];
            if (!['if', 'for', 'while', 'switch', 'catch'].includes(dependency)) collect(dependency);
        }
    };
    collect(caller[1]);
    const packedHash = runInNewContext(`${[...functions.values()].join('\n')}\n${caller[1]}`, Object.create(null), { timeout: 1000 });
    for (const input of ['', 'G21\r\nG1 X1 E0.1\n', 'peça\0日本語🚀\ud800', 'G1 X1 E0.1\n'.repeat(10000)]) {
        assert.equal(packedHash(input), hash(input));
        assert.equal(packedHash(input), digest(legacyBytes(input)));
    }
});
