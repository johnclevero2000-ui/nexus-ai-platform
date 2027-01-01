'use strict';

module.exports = {
  nombre: 'olvidar',
  descripcion: 'Quitar tus recordatorios',
  ejecutar(m, c) {
    const todos = c.almacen.leer('recordatorios', []);
    const quedan = todos.filter((r) => r.chat !== m.chat);
    c.almacen.guardar('recordatorios', quedan, true);
    const n = todos.length - quedan.length;
    return n ? 'Quité ' + n + (n === 1 ? ' recordatorio.' : ' recordatorios.') : 'No tenías recordatorios.';
  },
};
