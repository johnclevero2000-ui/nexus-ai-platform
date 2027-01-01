'use strict';
// Internet para tus funciones, solo en los sitios que aprobaste en NEXUS (permisos.json). Lo demás se rechaza.
const MAXIMO = 20 * 1024 * 1024;
const ESPERA = 20000;

function sitioDe(direccion) {
  let u;
  try {
    u = new URL(direccion);
  } catch (e) {
    throw new Error('la dirección «' + String(direccion).slice(0, 80) + '» no es válida');
  }
  if (u.protocol !== 'https:') throw new Error('solo se usan direcciones https');
  if (u.port && u.port !== '443') throw new Error('solo se usa el puerto normal de https');
  return u;
}

function revisar(direccion, permitidos) {
  const u = sitioDe(direccion);
  if (!permitidos.includes(u.hostname)) throw new Error('«' + u.hostname + '» no está permitido: apruébalo en NEXUS, en Construir → Permisos');
  return u;
}

/** Lee sin pasar del máximo, aunque el sitio no diga cuánto pesa. */
async function leer(r, maximo) {
  if (Number(r.headers.get('content-length')) > maximo) throw new Error('la respuesta pesa demasiado');
  if (!r.body || !r.body.getReader) {
    const todo = new Uint8Array(await r.arrayBuffer());
    if (todo.length > maximo) throw new Error('la respuesta pesa demasiado');
    return todo;
  }
  const partes = [];
  let peso = 0;
  const lector = r.body.getReader();
  for (;;) {
    const { done, value } = await lector.read();
    if (done) break;
    peso += value.length;
    if (peso > maximo) {
      await lector.cancel();
      throw new Error('la respuesta pesa demasiado');
    }
    partes.push(value);
  }
  const todo = new Uint8Array(peso);
  let en = 0;
  for (const p of partes) {
    todo.set(p, en);
    en += p.length;
  }
  return todo;
}

/** La de verdad. [pedir] se cambia en las pruebas. */
function crearWeb({ permitidos, pedir }) {
  const buscar = pedir || fetch;
  let minuto = 0;
  let usadas = 0;

  async function ir(direccion, opciones, maximo) {
    const o = opciones || {};
    const ahora = Math.floor(Date.now() / 60000);
    if (ahora !== minuto) {
      minuto = ahora;
      usadas = 0;
    }
    usadas += 1;
    if (usadas > 120) throw new Error('demasiadas consultas a internet en un minuto');
    let u = revisar(direccion, permitidos);
    let cuerpo = o.cuerpo;
    const cabeceras = Object.assign({}, o.cabeceras);
    if (cuerpo !== undefined && typeof cuerpo !== 'string' && !(cuerpo instanceof Uint8Array) && !(cuerpo instanceof URLSearchParams) && !(cuerpo instanceof FormData)) {
      cuerpo = JSON.stringify(cuerpo);
      if (!Object.keys(cabeceras).some((k) => k.toLowerCase() === 'content-type')) cabeceras['content-type'] = 'application/json';
    }
    const metodo = o.metodo || (cuerpo === undefined ? 'GET' : 'POST');
    for (let salto = 0; ; salto += 1) {
      let r;
      try {
        r = await buscar(u.href, { method: metodo, headers: cabeceras, body: cuerpo, redirect: 'manual', signal: AbortSignal.timeout(ESPERA) });
      } catch (e) {
        throw new Error('no se pudo llegar a ' + u.hostname);
      }
      if (r.status >= 300 && r.status < 400 && r.headers.get('location')) {
        if (salto >= 4) throw new Error(u.hostname + ' redirige demasiadas veces');
        const siguiente = revisar(new URL(r.headers.get('location'), u).href, permitidos);
        // Una clave no viaja a otro sitio, ni aunque esté permitido; y un envío no se repite solo.
        if (siguiente.hostname !== u.hostname) {
          if (metodo !== 'GET') throw new Error(u.hostname + ' quiso reenviar los datos a otro sitio');
          for (const k of Object.keys(cabeceras)) if (!/^(accept|accept-language|user-agent)$/i.test(k)) delete cabeceras[k];
        }
        u = siguiente;
        continue;
      }
      if (!r.ok) throw Object.assign(new Error(u.hostname + ' respondió ' + r.status), { estado: r.status });
      return leer(r, maximo || MAXIMO);
    }
  }
  const aTexto = (b) => new TextDecoder().decode(b);
  return {
    datos: (d, o) => ir(d, o),
    texto: async (d, o) => aTexto(await ir(d, o, 5 * 1024 * 1024)),
    json: async (d, o) => {
      const t = aTexto(await ir(d, o, 5 * 1024 * 1024));
      try {
        return JSON.parse(t);
      } catch (e) {
        throw new Error(new URL(d).hostname + ' no respondió con datos JSON');
      }
    },
  };
}

/** La del simulador y las pruebas: contesta con ejemplos/internet.json, «dirección sin parámetros»: respuesta. */
function webDeEjemplo({ permitidos, ejemplos }) {
  function dar(direccion) {
    revisar(direccion, permitidos);
    const claves = Object.keys(ejemplos || {}).filter((k) => direccion.startsWith(k)).sort((a, b) => b.length - a.length);
    if (!claves.length) throw new Error('Aquí no hay internet. Añade una respuesta de ejemplo para «' + direccion.split('?')[0] + '» en ejemplos/internet.json');
    return ejemplos[claves[0]];
  }
  return {
    datos: async (d) => new TextEncoder().encode(typeof dar(d) === 'string' ? dar(d) : JSON.stringify(dar(d))),
    texto: async (d) => (typeof dar(d) === 'string' ? dar(d) : JSON.stringify(dar(d))),
    json: async (d) => JSON.parse(JSON.stringify(dar(d))),
  };
}

module.exports = { crearWeb, webDeEjemplo };
