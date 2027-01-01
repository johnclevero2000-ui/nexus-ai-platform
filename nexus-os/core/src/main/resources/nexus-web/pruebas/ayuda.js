'use strict';
// Para probar tus rutas sin internet ni claves de verdad: const { pedir } = require('./ayuda.js'); await pedir('GET /api/estado', { parametros: {} })
const rutas = require('../servidor/rutas.js');
const { enMemoria } = require('../servidor/memoria.js');
const { webDeEjemplo } = require('../servidor/web.js');
const permisos = require('../permisos.json');
const ejemplos = require('../ejemplos/internet.json');

function contexto() {
  return { almacen: enMemoria(), web: webDeEjemplo({ permitidos: permisos.internet, ejemplos }), clave: () => 'clave-de-ejemplo' };
}

async function pedir(ruta, p, c) {
  if (!rutas[ruta]) throw new Error('no existe la ruta ' + ruta);
  const r = await rutas[ruta](Object.assign({ metodo: ruta.split(' ')[0], ruta: ruta.split(' ')[1], parametros: {}, datos: null, cabeceras: {} }, p), c || contexto());
  return JSON.parse(JSON.stringify(r === undefined ? null : r));
}

module.exports = { pedir, contexto };
