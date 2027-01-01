'use strict';
// Un mensaje cada día a la hora que elegiste. Cambia los textos en datos/diario.json: sale uno distinto cada día.
const textos = require('../../datos/diario.json');

module.exports = {
  nombre: 'diario',
  descripcion: 'Un mensaje cada día',
  hora: '08:00',
  ejecutar(c) {
    if (!textos.length) return null;
    const dia = Math.floor(Date.parse(c.reloj().fecha + 'T00:00:00Z') / 86400000);
    return textos[dia % textos.length];
  },
};
