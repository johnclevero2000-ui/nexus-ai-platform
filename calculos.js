function resumen(numeros) {
  const suma = numeros.reduce((a, b) => a + b, 0);
  return { cantidad: numeros.length, suma, media: numeros.length ? suma / numeros.length : 0 };
}

module.exports = { resumen };
