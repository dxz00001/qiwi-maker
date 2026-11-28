# Reproducible local slicer bundle

Use Node 24.22.1, npm 11.9.0 and the checked-in dependency lock. Installation
scripts are disabled; no package is fetched at app runtime.

```sh
git clone https://github.com/GridSpace/grid-apps /tmp/qiwi-kiri
git -C /tmp/qiwi-kiri checkout d138275bbe9d4e4030d8cb8b2dcf66607da9295a
cd scripts/local-slicer-check/bundle
npm ci --ignore-scripts --no-audit --no-fund
cp -a node_modules /tmp/qiwi-kiri/node_modules
cd ../../..
node scripts/local-slicer-check/bundle/build-kiri.mjs \
  --kiri /tmp/qiwi-kiri \
  --modules /tmp/qiwi-kiri/node_modules \
  --esbuild scripts/local-slicer-check/bundle/node_modules/esbuild/lib/main.js \
  --out /tmp/qiwi-slicer-output --metadata /tmp/qiwi-slicer-metadata
node scripts/local-slicer-check/bundle/md5.test.mjs
```

For a source archive without `.git`, pass `--commit` with that same pinned SHA.
Compare generated files before replacing packaged assets. The November 2026 MD5
replacement changed only `kiri-eng.js`; both workers and Manifold WASM remained
byte identical. `provenance/` records the exact output hashes and all six esbuild
metafiles, including prebundles. Their readable path placeholders do not affect
the JS output. Packages already distributed as prebundled JS (such as pngjs and
JSZip) also require their bundled license notices; see `SLICER-SUPPLEMENT.txt`.

The uncertain upstream Stack Overflow MD5 is excluded by a build alias.
`vendor/blueimp-md5/md5.mjs` is blueimp-md5 2.19.0 with its UMD wrapper replaced
by ESM exports of two existing raw-byte primitives. The algorithm is unchanged;
`SOURCE.json` records the official release URL and archive/original/adapted SHA256.
The adapter preserves Kiri's existing CRLF normalization and CESU-8 encoding,
including isolated surrogates. MD5 remains an archive compatibility checksum,
and must never be used for approval, authentication or integrity guarantees.

Tests cover the published RFC vectors, Node crypto comparisons, every byte,
all UTF-16 code units, padding boundaries and a large synthetic G-code checksum.
No test contacts or controls a physical printer.
