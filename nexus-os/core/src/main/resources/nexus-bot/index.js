'use strict';
// Arranca el bot. Las claves se leen de .env, que no sale de tu teléfono ni se sube a GitHub.
const fs = require('node:fs');
const path = require('node:path');
const { leerEntorno, revisar } = require('./src/entorno.js');
const { enArchivo } = require('./src/almacen.js');
const { crearBot } = require('./src/nucleo.js');

const RAIZ = __dirname;

/** Dos copias a la vez responderían doble y pueden cerrar la sesión. */
function bloquear(carpeta) {
  const archivo = path.join(carpeta, 'en-marcha.pid');
  fs.mkdirSync(carpeta, { recursive: true });
  try {
    const otro = Number(fs.readFileSync(archivo, 'utf8'));
    if (otro && otro !== process.pid) {
      process.kill(otro, 0);
      return null;
    }
  } catch (e) {
    if (e.code === 'EPERM') return null;
  }
  fs.writeFileSync(archivo, String(process.pid));
  return function () {
    fs.rmSync(archivo, { force: true });
  };
}

async function main() {
  const config = JSON.parse(fs.readFileSync(path.join(RAIZ, 'configuracion.json'), 'utf8'));
  const entorno = leerEntorno(path.join(RAIZ, '.env'));
  const faltan = revisar(config, entorno);
  if (faltan.length) {
    console.error('Falta configurar: ' + faltan.join(', ') + '.');
    console.error('Copia .env.example como .env y complétalo. El README explica de dónde sale cada dato.');
    return 2;
  }
  const memoria = path.join(RAIZ, 'memoria');
  const soltar = bloquear(memoria);
  if (!soltar) {
    console.error('Este bot ya está en marcha en otra ventana. Detén esa copia antes de abrir otra.');
    console.error('Si no lo está, borra el archivo memoria/en-marcha.pid.');
    return 3;
  }

  const almacen = enArchivo(path.join(memoria, 'datos.json'));
  const ia = config.ia && config.ia.activa ? require('./src/ia.js').crearIA({ config: config.ia, entorno, almacen }) : null;
  const administradores = (entorno.ADMINISTRADORES || '').split(',').map((x) => x.trim()).filter(Boolean);
  const permitidos = (entorno.PERMITIDOS || '').split(',').map((x) => x.trim()).filter(Boolean);
  const bot = crearBot({ config, almacen, ia, administradores, permitidos });
  const canal = require('./src/canales/' + config.canal + '.js');

  const control = new AbortController();
  const parar = function () {
    console.log('Deteniendo…');
    control.abort();
  };
  process.once('SIGINT', parar);
  process.once('SIGTERM', parar);
  try {
    return (await canal.iniciar({ bot, entorno, almacen, raiz: RAIZ, senal: control.signal, avisar: (t) => console.log(t) })) || 0;
  } finally {
    almacen.cerrar();
    soltar();
  }
}

main().then(
  (codigo) => process.exit(codigo),
  (error) => {
    console.error('El bot se detuvo: ' + error.message);
    process.exit(1);
  }
);
