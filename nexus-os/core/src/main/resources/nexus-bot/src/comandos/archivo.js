'use strict';
const { limpio } = require('../texto.js');

module.exports = {
  nombre: 'archivo',
  alias: ['archivos'],
  uso: '[nombre]',
  descripcion: 'Recibir un archivo',
  ejecutar(m, c) {
    const lista = c.config.archivos || [];
    if (!lista.length) return 'Todavía no hay archivos para enviar.';
    const q = limpio(c.args);
    const uno = q && (lista.find((a) => limpio(a.nombre) === q) || lista.find((a) => limpio(a.nombre).includes(q)));
    // Solo se envían los de la lista: nadie puede pedir otro archivo del teléfono.
    if (uno) return { tipo: 'archivo', ruta: uno.ruta, pie: uno.nombre };
    return (q ? 'No tengo ese archivo. ' : '') + 'Puedes pedir:\n' + lista.map((a) => '• ' + c.config.prefijo + 'archivo ' + a.nombre).join('\n');
  },
};
