// Lógica sin pantalla: se puede probar con Node.
function total(filas) {
  return filas.reduce((suma, f) => suma + f.importe, 0);
}

function celda(valor) {
  const texto = String(valor);
  return /[",\n]/.test(texto) ? '"' + texto.replaceAll('"', '""') + '"' : texto;
}

function csv(filas) {
  return ['concepto,importe', ...filas.map((f) => celda(f.nombre) + ',' + f.importe.toFixed(2))].join('\n');
}

if (typeof module !== 'undefined') module.exports = { total, csv };
