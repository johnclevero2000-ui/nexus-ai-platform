'use strict';
// Tu función propia. Recibe cada mensaje que no es un comando, también fotos, audios y ubicaciones, y devuelve la respuesta, o null para que siga el bot.
// Ejemplo: if (limpio(m.texto) === 'hola') return 'Hola, ' + m.nombre;
// Qué puede devolver: src/respuestas.js. Qué puede usar: contexto.almacen, contexto.web, contexto.clave, contexto.ia.

async function responder(m, contexto) {
  return null;
}

// Pon enGrupos en true para que también lea los mensajes de los grupos que no son comandos.
module.exports = { responder, enGrupos: false };
