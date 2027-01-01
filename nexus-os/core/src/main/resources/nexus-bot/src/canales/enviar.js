'use strict';
const fs = require('node:fs');
const path = require('node:path');

const MAXIMO = 20 * 1024 * 1024;

/** Abre un archivo de la carpeta «archivos» y de ninguna otra. */
function abrir(raiz, ruta) {
  const base = fs.realpathSync(path.join(raiz, 'archivos'));
  const archivo = fs.realpathSync(path.join(raiz, ruta));
  if (!archivo.startsWith(base + path.sep)) throw new Error('ese archivo está fuera de la carpeta «archivos»');
  if (fs.statSync(archivo).size > MAXIMO) throw new Error('el archivo pesa más de 20 MB');
  return { nombre: path.basename(archivo), datos: fs.readFileSync(archivo) };
}

const esperar = (ms, senal) => new Promise((listo) => {
  if (senal && senal.aborted) return listo();
  const t = setTimeout(listo, ms);
  if (senal) senal.addEventListener('abort', () => { clearTimeout(t); listo(); }, { once: true });
});

/** Revisa cada pocos segundos si hay recordatorios. Sin conexión esperan: al sacarlos de la lista ya no se repiten. */
function reloj(bot, mandar, senal, avisar, conectado, cada) {
  const t = setInterval(async () => {
    if (!conectado()) return;
    for (const p of bot.pendientes(Date.now())) {
      try {
        await mandar(p.chat, p.respuestas);
      } catch (e) {
        avisar('No se pudo enviar un recordatorio: ' + e.message);
      }
    }
  }, cada || 15000);
  senal.addEventListener('abort', () => clearInterval(t), { once: true });
}

module.exports = { abrir, esperar, reloj };
