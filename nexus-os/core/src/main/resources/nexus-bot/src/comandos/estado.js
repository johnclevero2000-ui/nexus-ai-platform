'use strict';

module.exports = {
  nombre: 'estado',
  descripcion: 'Resumen para quien administra',
  soloAdmin: true,
  ejecutar(m, c) {
    return 'Mensajes atendidos: ' + c.almacen.leer('mensajes', 0) + '\nConversaciones: ' + c.almacen.claves('visto:').length + '\nRecordatorios en espera: ' + c.almacen.leer('recordatorios', []).length;
  },
};
