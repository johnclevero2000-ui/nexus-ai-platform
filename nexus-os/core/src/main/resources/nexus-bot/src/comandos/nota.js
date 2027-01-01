'use strict';
const MAXIMO = 50;

module.exports = {
  nombre: 'nota',
  alias: ['notas'],
  uso: '[texto]',
  descripcion: 'Guardar una nota, o ver las tuyas',
  ejecutar(m, c) {
    const clave = 'notas:' + m.chat;
    const notas = c.almacen.leer(clave, []);
    const borrar = c.args.match(/^borrar\s+(\d{1,3})$/i);
    if (borrar) {
      const quitada = notas.splice(Number(borrar[1]) - 1, 1);
      if (!quitada.length) return 'No hay una nota con ese número.';
      c.almacen.guardar(clave, notas, true);
      return 'Borré: ' + quitada[0];
    }
    if (c.args) {
      if (notas.length >= MAXIMO) return 'Llegaste a ' + MAXIMO + ' notas. Borra alguna antes.';
      notas.push(c.args.slice(0, 500));
      c.almacen.guardar(clave, notas, true);
      return 'Guardada. Tienes ' + notas.length + '.';
    }
    return notas.length ? notas.map((n, i) => i + 1 + '. ' + n).join('\n') + '\n\nPara quitar una: ' + c.config.prefijo + 'nota borrar 1' : 'No tienes notas. Escribe ' + c.config.prefijo + 'nota y lo que quieras guardar.';
  },
};
