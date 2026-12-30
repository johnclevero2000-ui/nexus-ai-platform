const test = require('node:test');
const assert = require('node:assert');
const { resumen } = require('./calculos.js');

test('calcula la media', () => {
  assert.deepStrictEqual(resumen([2, 4]), { cantidad: 2, suma: 6, media: 3 });
});

test('una lista vacía no falla', () => {
  assert.strictEqual(resumen([]).media, 0);
});
