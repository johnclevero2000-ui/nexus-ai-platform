'use strict';

module.exports = {
  nombre: 'encuesta',
  alias: ['votar'],
  uso: 'pregunta | opción | opción',
  descripcion: 'Crear una encuesta',
  ejecutar(m, c) {
    const [pregunta, ...opciones] = c.args.split('|').map((x) => x.trim()).filter(Boolean);
    if (!pregunta || opciones.length < 2 || opciones.length > 10) return 'Escríbela así, con 2 a 10 opciones: ' + c.config.prefijo + 'encuesta ¿Qué día nos vemos? | Sábado | Domingo';
    return { tipo: 'encuesta', pregunta, opciones };
  },
};
