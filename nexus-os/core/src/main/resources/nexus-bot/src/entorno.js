'use strict';
const fs = require('node:fs');

const NECESARIAS = {
  telegram: ['TELEGRAM_TOKEN'],
  'whatsapp-oficial': ['WHATSAPP_TOKEN', 'WHATSAPP_NUMERO_ID', 'WHATSAPP_CLAVE_APP', 'WHATSAPP_VERIFICACION'],
  'whatsapp-baileys': ['NUMERO_DEL_BOT'],
};

/** Lee .env sin dependencias. Lo que ya esté definido en el sistema tiene prioridad. */
function leerEntorno(archivo) {
  const datos = {};
  let texto = '';
  try {
    texto = fs.readFileSync(archivo, 'utf8');
  } catch (e) {
    texto = '';
  }
  for (const linea of texto.split(/\r?\n/)) {
    const m = linea.match(/^\s*([A-Z][A-Z0-9_]*)\s*=\s*(.*?)\s*$/);
    if (m) datos[m[1]] = m[2].replace(/^(["'])(.*)\1$/, '$2');
  }
  for (const nombre of Object.keys(process.env)) if (/^[A-Z][A-Z0-9_]*$/.test(nombre)) datos[nombre] = process.env[nombre];
  return datos;
}

/** Qué datos faltan para este canal. Nombra la variable, nunca su valor. */
function revisar(config, entorno) {
  const lista = (NECESARIAS[config.canal] || []).slice();
  if (config.soloAutorizados) lista.push('PERMITIDOS');
  if (config.ia && config.ia.activa) lista.push('IA_URL', 'IA_CLAVE', 'IA_MODELO');
  return lista.filter((n) => !entorno[n]);
}

module.exports = { leerEntorno, revisar };
