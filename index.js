const { resumen } = require('./calculos.js');

const numeros = process.argv.slice(2).map(Number);
if (numeros.some(Number.isNaN)) {
  console.error('Escribe solo números, separados por espacios.');
  process.exit(2);
}
console.log(resumen(numeros.length ? numeros : [4, 8, 15, 16, 23, 42]));
