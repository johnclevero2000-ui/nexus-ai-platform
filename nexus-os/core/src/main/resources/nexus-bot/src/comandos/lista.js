'use strict';
const { limpio } = require('../texto.js');
const MAXIMO = 60;

module.exports = {
  nombre: 'lista',
  alias: ['pendientes', 'compras'],
  uso: '[cosa]',
  descripcion: 'Lista compartida: añadir, marcar y vaciar',
  ejecutar(m, c) {
    const clave = 'lista:' + m.chat;
    const p = c.config.prefijo;
    let cosas = c.almacen.leer(clave, []);
    const orden = c.args.match(/^(hecho|vaciar)(?:\s+(.+))?$/i);
    if (orden && limpio(orden[1]) === 'vaciar') {
      c.almacen.guardar(clave, null, true);
      return 'Lista vacía.';
    }
    if (orden && orden[2]) {
      const una = cosas.find((x) => limpio(x.texto) === limpio(orden[2]) || String(x.id) === orden[2]);
      if (!una) return 'Eso no está en la lista.';
      una.hecho = !una.hecho;
    } else if (c.args) {
      const nuevas = c.args.split(',').map((x) => x.trim()).filter(Boolean);
      if (cosas.length + nuevas.length > MAXIMO) return 'Caben ' + MAXIMO + ' cosas. Vacía la lista con ' + p + 'lista vaciar';
      let id = cosas.reduce((n, x) => Math.max(n, x.id), 0);
      for (const x of nuevas) cosas.push({ id: (id += 1), texto: x.slice(0, 100), hecho: false });
    }
    c.almacen.guardar(clave, cosas, true);
    if (!cosas.length) return 'La lista está vacía. Añade algo: ' + p + 'lista pan, leche';
    const faltan = cosas.filter((x) => !x.hecho);
    return { tipo: 'texto', texto: cosas.map((x) => (x.hecho ? '✅ ' : '⬜ ') + x.texto).join('\n'), botones: faltan.slice(0, 8).map((x) => ({ texto: '✓ ' + x.texto.slice(0, 16), valor: p + 'lista hecho ' + x.id })) };
  },
};
