'use strict';
const { rellenar } = require('../texto.js');

module.exports = {
  nombre: 'inicio',
  alias: ['start'],
  descripcion: 'Empezar',
  ejecutar(m, c) {
    c.almacen.guardar('visto:' + m.chat, m.ahora);
    return rellenar(c.config.bienvenida, c.valores) + '\n\nEscribe ' + c.config.prefijo + 'ayuda para ver lo que puedo hacer.';
  },
};
