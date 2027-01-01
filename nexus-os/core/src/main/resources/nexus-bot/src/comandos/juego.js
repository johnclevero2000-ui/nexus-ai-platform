'use strict';
// Un juego por turnos: enseña cómo seguir una conversación con esperar() y continuar().
const { limpio } = require('../texto.js');

module.exports = {
  nombre: 'juego',
  alias: ['adivina'],
  descripcion: 'Adivina el número del 1 al 100',
  ejecutar(m, c) {
    c.almacen.guardar('juego:' + m.chat + ':' + m.autor, { secreto: 1 + Math.floor(Math.random() * 100), intentos: 0 });
    c.esperar();
    return 'Pensé un número del 1 al 100. ¿Cuál es? Escribe «salir» para dejarlo.';
  },
  continuar(m, c) {
    const clave = 'juego:' + m.chat + ':' + m.autor;
    const x = c.almacen.leer(clave, null);
    if (!x) return null;
    if (limpio(m.texto) === 'salir') {
      c.almacen.guardar(clave, null);
      return 'Lo dejamos. Era el ' + x.secreto + '.';
    }
    c.esperar();
    const n = Number(m.texto.trim());
    if (!Number.isInteger(n) || n < 1 || n > 100) return 'Escribe un número del 1 al 100.';
    x.intentos += 1;
    if (n === x.secreto) {
      c.dejar();
      c.almacen.guardar(clave, null);
      const mejor = 'juego:mejor:' + m.chat;
      const marca = c.almacen.leer(mejor, 0);
      if (!marca || x.intentos < marca) c.almacen.guardar(mejor, x.intentos, true);
      return { tipo: 'texto', texto: '🎉 ¡Es el ' + n + '! Lo lograste en ' + x.intentos + (x.intentos === 1 ? ' intento' : ' intentos') + '.' + (marca && x.intentos >= marca ? ' La mejor marca es ' + marca + '.' : ' ¡Nueva marca!'), botones: [{ texto: 'Otra vez', valor: c.config.prefijo + 'juego' }] };
    }
    c.almacen.guardar(clave, x);
    return n < x.secreto ? 'Más alto ⬆️' : 'Más bajo ⬇️';
  },
};
