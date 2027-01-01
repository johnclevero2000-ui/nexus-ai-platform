'use strict';
// Lo común de las pruebas: un bot nuevo cada vez, sin conexión, sin tu cuenta y con las respuestas de ejemplos/internet.json.
const { crearBot } = require('../src/nucleo.js');
const { enMemoria } = require('../src/memoria.js');
const { webDeEjemplo } = require('../src/web.js');
const config = require('../configuracion.json');
const permisos = require('../permisos.json');
const ejemplos = require('../ejemplos/internet.json');

// Un lunes a mediodía en Lima.
const AHORA = Date.UTC(2027, 0, 4, 17, 0);

function bot(cambios, extra) {
  return crearBot(Object.assign({
    config: Object.assign({}, config, { soloAutorizados: false }, cambios), almacen: enMemoria(), administradores: ['1'], permitidos: ['7'], estricto: true,
    web: webDeEjemplo({ permitidos: permisos.internet, ejemplos }),
    clave: (nombre) => {
      if (!permisos.claves.includes(nombre)) throw new Error('la clave ' + nombre + ' no está en permisos.json');
      return 'clave-de-ejemplo';
    },
    ia: config.ia.activa ? { responder: async () => 'respuesta de la IA', pedir: async () => 'respuesta de la IA' } : null,
  }, extra));
}

/** Lo que contesta el bot, en un solo texto. Las fotos, encuestas y demás salen con su tipo. */
async function decir(b, texto, extra) {
  const r = await b.recibir(Object.assign({ chat: '7', autor: '7', nombre: 'Ana', texto, ahora: AHORA }, extra));
  return r.map((x) => x.texto || x.tipo).join('\n');
}

module.exports = { bot, decir, AHORA, config };
