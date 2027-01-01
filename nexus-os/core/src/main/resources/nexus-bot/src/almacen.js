'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { enMemoria } = require('./memoria.js');

/** La misma memoria, guardada en un archivo. Se escribe aparte y se cambia de golpe: un corte no lo deja a medias. */
function enArchivo(archivo) {
  let inicial = {};
  try {
    inicial = JSON.parse(fs.readFileSync(archivo, 'utf8'));
  } catch (e) {
    if (e.code !== 'ENOENT') {
      fs.copyFileSync(archivo, archivo + '.danado');
      console.error('La memoria no se pudo leer. Se guardó una copia y se empieza de nuevo.');
    }
  }
  const memoria = enMemoria(inicial);
  let pendiente = null;
  function escribir() {
    clearTimeout(pendiente);
    pendiente = null;
    fs.mkdirSync(path.dirname(archivo), { recursive: true });
    const nuevo = archivo + '.nuevo';
    fs.writeFileSync(nuevo, JSON.stringify(memoria.todo()), { mode: 0o600 });
    fs.renameSync(nuevo, archivo);
  }
  return {
    leer: memoria.leer,
    claves: memoria.claves,
    todo: memoria.todo,
    guardar(clave, valor, ahora) {
      memoria.guardar(clave, valor);
      if (ahora) escribir();
      else if (!pendiente) pendiente = setTimeout(escribir, 300);
    },
    cerrar() {
      if (pendiente) escribir();
    },
  };
}

module.exports = { enArchivo };
