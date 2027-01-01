'use strict';
const { limpio } = require('../texto.js');

module.exports = {
  nombre: 'avisos',
  alias: ['suscripciones'],
  descripcion: 'Activar o quitar los mensajes automáticos',
  ejecutar(m, c) {
    const p = c.config.prefijo;
    if (m.grupo && !m.admin && c.args) return 'En un grupo, los avisos los activa un administrador.';
    const t = c.args && c.tareas.find((x) => limpio(x.nombre) === limpio(c.args));
    if (t) {
      const si = !c.suscrito(t.nombre);
      c.suscribir(t.nombre, si);
      return si ? 'Activado: ' + t.descripcion + '. Para quitarlo, repite ' + p + 'avisos ' + t.nombre : 'Quitado: ' + t.descripcion + '.';
    }
    return { tipo: 'texto', texto: 'Mensajes automáticos. Toca uno para activarlo o quitarlo:\n\n' + c.tareas.map((x) => (c.suscrito(x.nombre) ? '✅ ' : '⬜ ') + x.descripcion).join('\n'), botones: c.tareas.map((x) => ({ texto: (c.suscrito(x.nombre) ? 'Quitar ' : 'Activar ') + x.nombre, valor: p + 'avisos ' + x.nombre })) };
  },
};
