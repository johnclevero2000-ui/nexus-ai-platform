'use strict';

module.exports = {
  nombre: 'ayuda',
  alias: ['menu', 'help'],
  descripcion: 'Ver esta lista',
  ejecutar(m, c) {
    const visibles = c.comandos.filter((x) => !x.soloAdmin);
    return c.config.nombre + '\n\n' + visibles.map((x) => c.config.prefijo + x.nombre + (x.uso ? ' ' + x.uso : '') + ' · ' + x.descripcion).join('\n');
  },
};
