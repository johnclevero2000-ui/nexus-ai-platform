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

/** Revisa cada pocos segundos si hay recordatorios o tareas. Sin conexión esperan: al sacarlos de la lista ya no se repiten. */
function reloj(bot, mandar, senal, avisar, conectado, cada) {
  let ocupado = false;
  const t = setInterval(async () => {
    if (!conectado()) return;
    if (ocupado) return;
    ocupado = true;
    const ahora = Date.now();
    const lista = bot.pendientes(ahora).concat(await bot.programadas(ahora).catch((e) => {
      avisar('Falló una tarea programada: ' + e.message);
      return [];
    }));
    for (const p of lista) {
      try {
        await mandar(p.chat, p.respuestas);
      } catch (e) {
        avisar('No se pudo enviar un aviso: ' + e.message);
      }
    }
    ocupado = false;
  }, cada || 15000);
  senal.addEventListener('abort', () => clearInterval(t), { once: true });
}

const TIPOS = { jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', gif: 'image/gif', mp4: 'video/mp4', '3gp': 'video/3gpp', mp3: 'audio/mpeg', m4a: 'audio/mp4', ogg: 'audio/ogg', opus: 'audio/ogg', wav: 'audio/wav', pdf: 'application/pdf', txt: 'text/plain', csv: 'text/csv', json: 'application/json', zip: 'application/zip', docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document', xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' };
const NORMAL = { foto: 'jpg', video: 'mp4', audio: 'mp3', voz: 'ogg', sticker: 'webp', archivo: 'bin' };
const extension = (nombre) => (String(nombre).match(/\.([a-z0-9]{1,5})$/i) || [])[1] || '';
const tipoDe = (nombre) => TIPOS[extension(nombre).toLowerCase()] || 'application/octet-stream';

/** El contenido de una foto, audio, vídeo, sticker o archivo: de la carpeta «archivos», de un sitio aprobado o hecho por tu función. */
async function medio(raiz, r, web) {
  let nombre = r.nombre ? String(r.nombre).replace(/[\\/\n]/g, '_').slice(0, 80) : '';
  let datos;
  if (r.ruta) {
    const a = abrir(raiz, r.ruta);
    nombre = nombre || a.nombre;
    datos = a.datos;
  } else if (r.url) {
    datos = Buffer.from(await web.datos(r.url));
    nombre = nombre || decodeURIComponent(new URL(r.url).pathname.split('/').pop() || '').slice(0, 80);
  } else datos = typeof r.datos === 'string' ? Buffer.from(r.datos, 'utf8') : Buffer.from(r.datos);
  if (datos.length > MAXIMO) throw new Error('el archivo pesa más de 20 MB');
  if (!extension(nombre)) nombre = (nombre || r.tipo) + '.' + NORMAL[r.tipo];
  return { nombre, datos, mime: tipoDe(nombre) };
}

module.exports = { abrir, medio, esperar, reloj, tipoDe, MAXIMO };
