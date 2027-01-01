'use strict';
/** Memoria que dura mientras el programa está abierto. La usan las pruebas y el simulador. */
function enMemoria(inicial) {
  const datos = new Map(Object.entries(inicial || {}));
  return {
    leer(clave, porDefecto) {
      return datos.has(clave) ? JSON.parse(JSON.stringify(datos.get(clave))) : porDefecto;
    },
    guardar(clave, valor) {
      if (valor === undefined || valor === null) datos.delete(clave);
      else datos.set(clave, JSON.parse(JSON.stringify(valor)));
    },
    claves(prefijo) {
      return Array.from(datos.keys()).filter((k) => k.startsWith(prefijo));
    },
    todo() {
      return Object.fromEntries(datos);
    },
    cerrar() {},
  };
}

module.exports = { enMemoria };
