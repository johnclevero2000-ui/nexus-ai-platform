'use strict';
const productos = require('../../datos/catalogo.json');
const { limpio } = require('../texto.js');

function linea(p, moneda) {
  return '• ' + p.nombre + ': ' + moneda + ' ' + Number(p.precio).toFixed(2) + (p.descripcion ? '\n  ' + p.descripcion : '');
}

module.exports = {
  nombre: 'catalogo',
  alias: ['productos', 'buscar', 'precio'],
  uso: '[palabra]',
  descripcion: 'Ver productos y precios',
  ejecutar(m, c) {
    const q = limpio(c.args);
    const lista = productos.filter((p) => !q || limpio(p.nombre + ' ' + (p.descripcion || '') + ' ' + (p.categoria || '')).includes(q));
    if (!lista.length) return q ? 'No encontré «' + c.args.slice(0, 60) + '». Escribe ' + c.config.prefijo + 'catalogo para ver todo.' : 'Todavía no hay productos en el catálogo.';
    const resto = lista.length - 20;
    return (q ? 'Encontré esto:' : 'Nuestro catálogo:') + '\n\n' + lista.slice(0, 20).map((p) => linea(p, c.config.moneda)).join('\n') + (resto > 0 ? '\n\nY ' + resto + ' más. Añade una palabra para buscar.' : '');
  },
};
