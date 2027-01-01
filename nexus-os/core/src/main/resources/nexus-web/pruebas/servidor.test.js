'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { pedir } = require('./ayuda.js');

test('el servidor responde', async () => {
  assert.deepStrictEqual(await pedir('GET /api/estado'), { bien: true });
});
