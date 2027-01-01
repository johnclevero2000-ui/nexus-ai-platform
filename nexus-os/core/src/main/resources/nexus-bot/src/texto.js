'use strict';
/** «Café» y «cafe» se comparan igual. */
function limpio(texto) {
  return String(texto || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/\s+/g, ' ').trim();
}

/** Busca palabras enteras, no trozos: «sol» no está en «consola». */
function contiene(texto, palabra) {
  const p = limpio(palabra);
  if (!p) return false;
  return (' ' + limpio(texto).replace(/[^a-z0-9]+/g, ' ') + ' ').includes(' ' + p.replace(/[^a-z0-9]+/g, ' ').trim() + ' ');
}

/** Cambia {nombre} y {bot} por su valor. */
function rellenar(plantilla, valores) {
  return String(plantilla || '').replace(/\{(\w+)\}/g, (todo, clave) => (clave in valores ? String(valores[clave]) : todo));
}

/** Parte un texto largo sin cortar líneas si se puede. */
function trozos(texto, maximo) {
  const salida = [];
  let resto = String(texto);
  while (resto.length > maximo) {
    let corte = resto.lastIndexOf('\n', maximo);
    if (corte < maximo / 2) corte = maximo;
    salida.push(resto.slice(0, corte));
    resto = resto.slice(corte).replace(/^\n/, '');
  }
  if (resto) salida.push(resto);
  return salida;
}

module.exports = { limpio, contiene, rellenar, trozos };
