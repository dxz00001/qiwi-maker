import fs from 'node:fs';
import vm from 'node:vm';
import assert from 'node:assert/strict';

const source = fs.readFileSync(new URL('../android/app/src/main/assets/catalog/extract.js', import.meta.url), 'utf8');
new vm.Script(source); // Validate the entire script, including the DOM extraction around the helper.
const start = source.indexOf('  function relatedModelImage');
const end = source.indexOf('  function imgsOf', start);
assert.ok(start >= 0 && end > start);
const context = {
  URL, MODE: 'detail',
  location: { href: 'https://www.printables.com/model/123-current', hostname: 'www.printables.com', pathname: '/model/123-current' },
};
vm.createContext(context);
vm.runInContext(source.slice(start, end), context);
const image = href => ({ closest: () => ({ getAttribute: () => href }) });
assert.equal(context.relatedModelImage(image('/model/123-current')), false);
assert.equal(context.relatedModelImage(image('/model/123-another-slug')), false);
assert.equal(context.relatedModelImage(image('/model/999-related')), true);
assert.equal(context.relatedModelImage(image('https://printables.com/model/999-related')), true);
assert.equal(context.relatedModelImage(image('https://media.printables.com/model/321.jpg')), false);
assert.equal(context.relatedModelImage(image('https://media.printables.com/photo.jpg?next=/model/999')), false);
assert.equal(context.relatedModelImage({ closest: () => null }), false);
context.MODE = 'feed';
assert.equal(context.relatedModelImage(image('/model/999-related')), false);
console.log('PASS: gallery retains own/CDN photos and excludes links to related models');
