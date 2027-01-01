'use strict';
const UNIDADES = { m: 60000, min: 60000, minuto: 60000, minutos: 60000, h: 3600000, hora: 3600000, horas: 3600000, d: 86400000, dia: 86400000, dias: 86400000 };
const { limpio } = require('../texto.js');
const MAXIMO = 20;

module.exports = {
  nombre: 'recordar',
  uso: '30 m comprar pan',
  descripcion: 'Avisarte más tarde (m, h o d)',
  ejecutar(m, c) {
    const p = c.config.prefijo;
    const x = c.args.match(/^(\d{1,4})\s*([a-zA-Zí]*)\s+([\s\S]+)$/);
    const unidad = x ? UNIDADES[limpio(x[2] || 'm')] : 0;
    const tope = c.config.recordatorioMaximoHoras * 3600000;
    // «/recordar 10 comprar pan»: sin unidad son minutos, y la palabra que sigue es parte del texto.
    const espera = x ? Number(x[1]) * (unidad || 60000) : 0;
    const texto = x ? (unidad ? x[3] : (x[2] + ' ' + x[3]).trim()) : '';
    if (!x || !espera || !texto) return 'Escríbelo así: ' + p + 'recordar 30 m comprar pan';
    if (espera > tope) return 'El máximo es de ' + Math.floor(tope / 3600000) + ' horas.';
    const todos = c.almacen.leer('recordatorios', []);
    if (todos.filter((r) => r.chat === m.chat).length >= MAXIMO) return 'Ya tienes ' + MAXIMO + ' recordatorios. Escribe ' + p + 'olvidar para quitarlos.';
    todos.push({ chat: m.chat, cuando: m.ahora + espera, texto: texto.slice(0, 300) });
    c.almacen.guardar('recordatorios', todos, true);
    const min = Math.round(espera / 60000);
    return 'Listo. Te aviso en ' + (min < 60 ? min + ' min' : min < 1440 ? Math.round(min / 6) / 10 + ' h' : Math.round(min / 144) / 10 + ' d') + ': ' + texto.slice(0, 300);
  },
};
