'use strict';

module.exports = {
  nombre: 'gasto',
  alias: ['gastos'],
  uso: '12.50 almuerzo',
  descripcion: 'Apuntar gastos y ver el total del mes',
  ejecutar(m, c) {
    const mes = c.reloj().fecha.slice(0, 7);
    const clave = 'gastos:' + m.chat + ':' + mes;
    const todos = c.almacen.leer(clave, []);
    const dinero = (n) => c.config.moneda + ' ' + n.toFixed(2);
    const p = c.config.prefijo;
    if (/^borrar$/i.test(c.args)) {
      const q = todos.pop();
      if (!q) return 'No hay gastos este mes.';
      c.almacen.guardar(clave, todos, true);
      return 'Quité ' + dinero(q.n) + ' de ' + q.que + '.';
    }
    const x = c.args.match(/^(\d{1,7}(?:[.,]\d{1,2})?)\s+(.+)$/);
    if (x) {
      if (todos.length >= 500) return 'Llegaste a 500 gastos este mes.';
      todos.push({ n: Number(x[1].replace(',', '.')), que: x[2].trim().slice(0, 60) });
      c.almacen.guardar(clave, todos, true);
    } else if (c.args) return 'Escríbelo así: ' + p + 'gasto 12.50 almuerzo';
    if (!todos.length) return 'Sin gastos este mes. Apunta uno: ' + p + 'gasto 12.50 almuerzo';
    const total = todos.reduce((s, q) => s + q.n, 0);
    return (x ? 'Apuntado. ' : '') + 'Este mes: ' + dinero(total) + ' en ' + todos.length + (todos.length === 1 ? ' gasto' : ' gastos') + '.\n\nÚltimos:\n' + todos.slice(-5).map((q) => '• ' + q.que + ': ' + dinero(q.n)).join('\n') + '\n\nPara quitar el último: ' + p + 'gasto borrar';
  },
};
