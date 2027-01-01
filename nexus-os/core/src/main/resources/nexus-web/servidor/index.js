'use strict';
// Sirve tu página y las rutas de rutas.js. Aquí viven las claves de pago y los datos compartidos: nunca llegan al navegador.
// Arrancarlo: node servidor/index.js, y abre http://127.0.0.1:3000
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const { crearWeb } = require('./web.js');
const { enArchivo } = require('./almacen.js');
const rutas = require('./rutas.js');

const RAIZ = path.resolve(__dirname, '..');
const MAXIMO = 1024 * 1024;
const TIPOS = { html: 'text/html; charset=utf-8', css: 'text/css; charset=utf-8', js: 'text/javascript; charset=utf-8', mjs: 'text/javascript; charset=utf-8', json: 'application/json; charset=utf-8', svg: 'image/svg+xml', png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp', ico: 'image/x-icon', woff2: 'font/woff2', mp3: 'audio/mpeg', mp4: 'video/mp4', wav: 'audio/wav', wasm: 'application/wasm', txt: 'text/plain; charset=utf-8', webmanifest: 'application/manifest+json' };
// Lo que no se enseña aunque alguien escriba su dirección.
const PRIVADO = /^(?:servidor|memoria|pruebas|ejemplos|node_modules)(?:\/|$)|(?:^|\/)\.|^(?:permisos\.json|package(?:-lock)?\.json|README\.md)$/i;

function leerJson(archivo, porDefecto) {
  try {
    return JSON.parse(fs.readFileSync(archivo, 'utf8'));
  } catch (e) {
    return porDefecto;
  }
}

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
  return Object.assign(datos, process.env);
}

/** Un archivo de la página, o null si no existe o es privado. */
function archivoDe(ruta) {
  let limpia;
  try {
    limpia = decodeURIComponent(ruta).replace(/^\/+/, '');
  } catch (e) {
    return null;
  }
  if (limpia.includes('\0') || limpia.includes('\\')) return null;
  let entero = path.resolve(RAIZ, limpia || 'index.html');
  try {
    if (fs.statSync(entero).isDirectory()) entero = path.join(entero, 'index.html');
    entero = fs.realpathSync(entero);
  } catch (e) {
    return null;
  }
  const relativa = path.relative(fs.realpathSync(RAIZ), entero).split(path.sep).join('/');
  return relativa.startsWith('..') || PRIVADO.test(relativa) || !fs.statSync(entero).isFile() ? null : entero;
}

function crearServidor({ web, clave, almacen, avisar }) {
  const visitas = new Map();
  /** Como mucho 240 peticiones por minuto a las rutas desde la misma dirección. */
  function frenar(ip) {
    const minuto = Math.floor(Date.now() / 60000);
    if (visitas.size > 5000) visitas.clear();
    const v = visitas.get(ip);
    const n = v && v.minuto === minuto ? v.n + 1 : 1;
    visitas.set(ip, { minuto, n });
    return n > 240;
  }
  function cuerpoDe(pet) {
    return new Promise((listo, mal) => {
      const partes = [];
      let peso = 0;
      pet.on('data', (d) => {
        peso += d.length;
        if (peso > MAXIMO) {
          mal(Object.assign(new Error('demasiado grande'), { estado: 413 }));
          pet.resume();
        } else partes.push(d);
      });
      pet.on('end', () => listo(Buffer.concat(partes).toString('utf8')));
      pet.on('error', mal);
    });
  }

  // Ninguna petición rara puede tumbar el servidor.
  return http.createServer((pet, res) => atender(pet, res).catch((e) => {
    avisar('Petición que no se pudo atender: ' + e.message);
    if (!res.headersSent) res.writeHead(500);
    res.end();
  }));

  async function atender(pet, res) {
    const cabeceras = { 'x-content-type-options': 'nosniff', 'referrer-policy': 'same-origin' };
    const dar = (estado, tipo, datos) => {
      res.writeHead(estado, Object.assign({ 'content-type': tipo }, cabeceras));
      res.end(pet.method === 'HEAD' ? undefined : datos);
    };
    const error = (estado, texto) => dar(estado, TIPOS.json, JSON.stringify({ error: texto }));
    let u;
    try {
      u = new URL(pet.url, 'http://local');
    } catch (e) {
      return error(400, 'dirección no válida');
    }
    const funcion = rutas[pet.method + ' ' + u.pathname];
    if (funcion) {
      if (frenar(pet.socket.remoteAddress)) return error(429, 'demasiadas peticiones');
      // Otra página no puede usar tus rutas desde el navegador de quien te visita.
      const origen = pet.headers.origin;
      if (origen && origen !== 'https://' + pet.headers.host && origen !== 'http://' + pet.headers.host) return error(403, 'origen no permitido');
      try {
        const texto = pet.method === 'GET' || pet.method === 'HEAD' ? '' : await cuerpoDe(pet);
        let datos = null;
        if (texto) {
          try {
            datos = JSON.parse(texto);
          } catch (e) {
            return error(400, 'los datos tienen que ser JSON');
          }
        }
        const r = await funcion({ metodo: pet.method, ruta: u.pathname, parametros: Object.fromEntries(u.searchParams), datos, cabeceras: pet.headers }, { web, clave, almacen });
        if (r && typeof r === 'object' && Number.isInteger(r.estado) && 'datos' in r) return dar(r.estado, TIPOS.json, JSON.stringify(r.datos));
        return typeof r === 'string' ? dar(200, TIPOS.txt, r) : dar(200, TIPOS.json, JSON.stringify(r === undefined ? null : r));
      } catch (e) {
        if (e.estado === 413) return error(413, 'demasiado grande');
        avisar('Falló ' + pet.method + ' ' + u.pathname + ': ' + e.message);
        return error(500, 'ahora mismo no se pudo');
      }
    }
    if (pet.method !== 'GET' && pet.method !== 'HEAD') return error(404, 'no existe');
    const archivo = archivoDe(u.pathname);
    if (!archivo) return error(404, 'no existe');
    return dar(200, TIPOS[archivo.split('.').pop().toLowerCase()] || 'application/octet-stream', fs.readFileSync(archivo));
  }
}

function main() {
  const entorno = leerEntorno(path.join(RAIZ, '.env'));
  const permisos = leerJson(path.join(RAIZ, 'permisos.json'), {});
  const claves = permisos.claves || [];
  const almacen = enArchivo(path.join(RAIZ, 'memoria', 'datos.json'));
  const clave = (nombre) => {
    if (!claves.includes(nombre)) throw new Error('la clave ' + nombre + ' no está en permisos.json: apruébala en NEXUS');
    if (!entorno[nombre]) throw new Error('falta ' + nombre + ' en el archivo .env');
    return entorno[nombre];
  };
  const faltan = claves.filter((n) => !entorno[n]);
  if (faltan.length) console.log('Aviso: falta ' + faltan.join(', ') + ' en .env. Lo que dependa de eso no funcionará; lo demás, sí.');
  const servidor = crearServidor({ web: crearWeb({ permitidos: permisos.internet || [] }), clave, almacen, avisar: (t) => console.error(t) });
  const puerto = Number(entorno.PUERTO || 3000);
  servidor.on('error', (e) => {
    console.error(e.code === 'EADDRINUSE' ? 'El puerto ' + puerto + ' está ocupado. Cambia PUERTO en .env.' : 'No se pudo arrancar: ' + e.message);
    process.exit(1);
  });
  servidor.listen(puerto, entorno.DIRECCION || '127.0.0.1', () => console.log('Abre http://127.0.0.1:' + servidor.address().port + ' · Ctrl + C para detenerlo.'));
  const parar = () => {
    almacen.cerrar();
    process.exit(0);
  };
  process.once('SIGINT', parar);
  process.once('SIGTERM', parar);
}

if (require.main === module) main();

module.exports = { crearServidor };
