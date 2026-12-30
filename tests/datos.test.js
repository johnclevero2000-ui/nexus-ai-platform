const test = require('node:test');
const assert = require('node:assert');
const { total, csv } = require('../datos.js');

test('suma los importes', () => {
  assert.strictEqual(total([{ nombre: 'a', importe: 2.5 }, { nombre: 'b', importe: 1 }]), 3.5);
});

test('el CSV protege las comas', () => {
  assert.strictEqual(csv([{ nombre: 'pan, leche', importe: 4 }]), 'concepto,importe\n"pan, leche",4.00');
});
