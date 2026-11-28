import fs from 'node:fs';
import vm from 'node:vm';
import assert from 'node:assert/strict';
const script = fs.readFileSync(new URL('../android/app/src/main/assets/catalog/sites/makerworld.js', import.meta.url), 'utf8');
function extract(instances) {
  const document = {getElementById: () => ({textContent: JSON.stringify({props: {pageProps: {design: {id: 123, instances}}}})}), querySelectorAll: () => []};
  return vm.runInNewContext(script, {window: {__qiwiDlAction: 'mw-list'}, document,
    location: {href: 'https://makerworld.com/en/models/123', pathname: '/en/models/123', hash: ''}, navigator: {userAgent: 'fixture'}}).list;
}
const result = extract([{id: 7, title: 'Original profile', prediction: 14760, weight: 181,
  extention: {modelInfo: {plates: [{prediction: 3600, filaments: [{usedG: '12.5'}, {usedG: '2.5'}]}]}}}]);
assert.equal(result.status, 'done');
assert.equal(result.instances[0].prediction, 14760);
assert.equal(result.instances[0].weight, 181);
assert.equal(result.instances[0].plateEstimates[0].filaments[0].usedG, 12.5);
const unknown = extract([{id: 7, prediction: NaN, weight: Infinity, extention: {modelInfo: {plates: Array(201).fill({prediction: 1, weight: 1})}}}]).instances[0];
assert.equal(unknown.prediction, null);
assert.equal(unknown.weight, null);
assert.equal(unknown.plateEstimates, null); // Never summarize a truncated subset as the total.
console.log('PASS: packaged MakerWorld download adapter preserves bounded numeric estimates, without partial totals');
