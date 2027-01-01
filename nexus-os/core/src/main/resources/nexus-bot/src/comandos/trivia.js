'use strict';
const { limpio } = require('../texto.js');
const preguntas = require('../../datos/trivia.json');

module.exports = {
  nombre: 'trivia',
  alias: ['pregunta', 'quiz'],
  descripcion: 'Una pregunta con opciones, y los puntos de cada uno',
  ejecutar(m, c) {
    const p = c.config.prefijo;
    const clave = 'trivia:' + m.chat;
    const puntos = c.almacen.leer('puntos:' + m.chat, {});
    if (limpio(c.args) === 'puntos') {
      const l = Object.values(puntos).sort((a, b) => b.n - a.n).slice(0, 10);
      return l.length ? l.map((x, i) => i + 1 + '. ' + x.nombre + ': ' + x.n).join('\n') : 'Nadie tiene puntos todavía.';
    }
    const actual = c.almacen.leer(clave, null);
    const dicha = c.args.match(/^r(\d+)-(\d+)$/);
    if (dicha) {
      if (!actual || actual.turno !== Number(dicha[1])) return 'Esa pregunta ya se respondió. Pide otra con ' + p + 'trivia';
      const q = preguntas[actual.i];
      c.almacen.guardar(clave, { turno: actual.turno, usadas: actual.usadas, i: null });
      const bien = Number(dicha[2]) === q.correcta;
      if (bien) {
        const yo = puntos[m.autor] || { nombre: '', n: 0 };
        puntos[m.autor] = { nombre: m.nombre || 'Alguien', n: yo.n + 1 };
        c.almacen.guardar('puntos:' + m.chat, puntos, true);
      }
      return { tipo: 'texto', texto: (bien ? '✅ ¡Correcto' + (m.nombre ? ', ' + m.nombre : '') + '!' : '❌ No. Era: ' + q.opciones[q.correcta]) + (q.dato ? '\n' + q.dato : ''), botones: [{ texto: 'Otra', valor: p + 'trivia' }, { texto: 'Puntos', valor: p + 'trivia puntos' }] };
    }
    if (!preguntas.length) return 'Todavía no hay preguntas en datos/trivia.json.';
    let usadas = actual ? actual.usadas : [];
    if (usadas.length >= preguntas.length) usadas = [];
    const libres = preguntas.map((q, i) => i).filter((i) => !usadas.includes(i));
    const i = libres[Math.floor(Math.random() * libres.length)];
    const turno = (actual ? actual.turno : 0) + 1;
    c.almacen.guardar(clave, { turno, i, usadas: usadas.concat(i) });
    return { tipo: 'texto', texto: '❓ ' + preguntas[i].pregunta, botones: preguntas[i].opciones.map((x, n) => ({ texto: x, valor: p + 'trivia r' + turno + '-' + n })) };
  },
};
