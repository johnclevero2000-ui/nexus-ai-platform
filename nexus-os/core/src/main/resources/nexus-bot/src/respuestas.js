'use strict';
// Las respuestas que entiende el bot, iguales para todos los canales. Cada canal las traduce a lo que admite.
// Un texto suelto vale como respuesta. Las demás:
//   { tipo: 'texto', texto, botones: ['Sí', { texto: 'Ver más', valor: '/ver 2' }] }
//   { tipo: 'foto' | 'video' | 'audio' | 'voz' | 'sticker' | 'archivo', ruta | url | datos, nombre, pie }
//   { tipo: 'encuesta', pregunta, opciones, varias }   { tipo: 'ubicacion', lat, lon, nombre }   { tipo: 'borrar' }
const MEDIOS = ['foto', 'video', 'audio', 'voz', 'sticker', 'archivo'];

function boton(b) {
  const x = typeof b === 'string' ? { texto: b, valor: b } : { texto: String(b.texto || ''), valor: String(b.valor || b.texto || '') };
  if (!x.texto.trim()) throw new Error('un botón necesita texto');
  // Es lo que admite Telegram. Se cuenta en bytes: una tilde ocupa dos.
  if (new TextEncoder().encode(x.valor).length > 64) throw new Error('el valor del botón «' + x.texto + '» pasa de 64 bytes');
  return x;
}

function una(r) {
  if (typeof r === 'number' || typeof r === 'boolean') r = String(r);
  if (typeof r === 'string') return { tipo: 'texto', texto: r };
  if (!r || typeof r !== 'object') throw new Error('una respuesta tiene que ser un texto o un objeto con «tipo»');
  const tipo = r.tipo || 'texto';
  if (tipo === 'texto') {
    if (!String(r.texto || '').trim()) throw new Error('la respuesta no tiene texto');
    const botones = (r.botones || []).flat().map(boton);
    if (botones.length > 24) throw new Error('como mucho 24 botones');
    return botones.length ? { tipo, texto: String(r.texto), botones } : { tipo, texto: String(r.texto) };
  }
  if (MEDIOS.includes(tipo)) {
    if (!r.ruta && !r.url && !r.datos) throw new Error('«' + tipo + '» necesita ruta, url o datos');
    return r;
  }
  if (tipo === 'encuesta') {
    const opciones = (r.opciones || []).map((x) => String(x).trim()).filter(Boolean);
    if (!String(r.pregunta || '').trim() || opciones.length < 2 || opciones.length > 10) throw new Error('una encuesta necesita pregunta y de 2 a 10 opciones');
    return { tipo, pregunta: String(r.pregunta).slice(0, 250), opciones: opciones.map((x) => x.slice(0, 100)), varias: Boolean(r.varias) };
  }
  if (tipo === 'ubicacion') {
    if (!Number.isFinite(Number(r.lat)) || !Number.isFinite(Number(r.lon))) throw new Error('una ubicación necesita lat y lon');
    return { tipo, lat: Number(r.lat), lon: Number(r.lon), nombre: r.nombre ? String(r.nombre) : '' };
  }
  if (tipo === 'borrar') return { tipo };
  throw new Error('no existe el tipo de respuesta «' + tipo + '»');
}

function respuestas(valor) {
  return (Array.isArray(valor) ? valor : [valor]).filter((x) => x !== undefined && x !== null && x !== '' && x !== false && x !== true).map(una);
}

/** Para los canales sin botones o sin encuestas: las mismas opciones, numeradas. */
function numeradas(r) {
  if (r.tipo === 'encuesta') return r.pregunta + '\n\n' + r.opciones.map((x, i) => i + 1 + '. ' + x).join('\n');
  return r.texto + '\n\n' + r.botones.map((b, i) => i + 1 + '. ' + b.texto).join('\n') + '\n\nResponde con el número.';
}

module.exports = { respuestas, numeradas, MEDIOS };
