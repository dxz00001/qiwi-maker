// Kiri's hash(string) compatibility adapter. The MD5 implementation is the
// pinned MIT blueimp-md5 2.19.0 source; see vendor/blueimp-md5/SOURCE.json.
import { rstrMD5, rstr2hex } from './vendor/blueimp-md5/md5.mjs';

export function hash(value) {
    // Keep Kiri's historical CRLF normalization and UTF-16-code-unit encoding
    // (CESU-8), including isolated surrogates. Do not silently change existing
    // archive checksums by replacing this with TextEncoder's UTF-8 encoding.
    const normalized = value.replace(/\r\n/g, '\n');
    const bytes = [];
    for (let i = 0; i < normalized.length; i++) {
        const code = normalized.charCodeAt(i);
        if (code < 0x80) bytes.push(String.fromCharCode(code));
        else if (code < 0x800) bytes.push(String.fromCharCode(0xc0 | (code >> 6), 0x80 | (code & 0x3f)));
        else bytes.push(String.fromCharCode(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f)));
    }
    return rstr2hex(rstrMD5(bytes.join('')));
}
