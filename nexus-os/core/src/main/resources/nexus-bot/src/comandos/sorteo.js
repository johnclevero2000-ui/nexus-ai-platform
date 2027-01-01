'use strict';

/** Cualquiera abre un sorteo y los demás se apuntan; o se elige de una lista escrita. */
module.exports = {
  nombre: 'sorteo',
  alias: ['elegir'],
  uso: '[Ana, Luis, Rosa]',
  descripcion: 'Elegir al azar, o abrir un sorteo para apuntarse',
  ejecutar(m, c) {
    const clave = 'sorteo:' + m.chat;
    const p = c.config.prefijo;
    const alguien = (l) => l[Math.floor(Math.random() * l.length)];
    const abierto = c.almacen.leer(clave, null);
    const orden = c.args.toLowerCase();
    if (orden === 'entrar') {
      if (!abierto) return 'No hay ningún sorteo abierto. Ábrelo con ' + p + 'sorteo';
      if (abierto.gente.some((x) => x.id === m.autor)) return (m.nombre || 'Ya') + ', ya estabas dentro. Participan ' + abierto.gente.length + '.';
      abierto.gente.push({ id: m.autor, nombre: m.nombre || 'Alguien' });
      c.almacen.guardar(clave, abierto, true);
      return (m.nombre || 'Alguien') + ' entra en el sorteo. Participan ' + abierto.gente.length + '.';
    }
    if (orden === 'sacar') {
      if (!abierto) return 'No hay ningún sorteo abierto.';
      if (abierto.de !== m.autor && !m.admin) return 'Solo puede sacarlo quien lo abrió.';
      if (!abierto.gente.length) return 'Todavía no se apuntó nadie.';
      c.almacen.guardar(clave, null, true);
      return '🎉 Gana ' + alguien(abierto.gente).nombre + ', entre ' + abierto.gente.length + '.';
    }
    const nombres = c.args.split(',').map((x) => x.trim()).filter(Boolean);
    if (nombres.length > 1) return '🎉 Sale: ' + alguien(nombres);
    if (abierto && abierto.de !== m.autor) return 'Ya hay un sorteo abierto. Entra con ' + p + 'sorteo entrar';
    c.almacen.guardar(clave, { de: m.autor, gente: [] }, true);
    return { tipo: 'texto', texto: 'Sorteo abierto. Quien quiera participar, que entre. Para elegir de una lista: ' + p + 'sorteo Ana, Luis, Rosa', botones: [{ texto: 'Entrar', valor: p + 'sorteo entrar' }, { texto: 'Sacar ganador', valor: p + 'sorteo sacar' }] };
  },
};
