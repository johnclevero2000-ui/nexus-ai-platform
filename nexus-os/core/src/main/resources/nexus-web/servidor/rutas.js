'use strict';
// Las rutas de tu servidor. Cada una: 'MÉTODO /api/nombre': async (p, c) => lo que se responde.
//   p: { metodo, ruta, parametros, datos }, con los parámetros de la dirección y los datos JSON enviados.
//   c.web.json(url, { metodo, cabeceras, cuerpo }): internet, solo en los sitios de permisos.json.
//   c.clave('SERVICIO_CLAVE'): una clave de .env. c.almacen.leer(clave, porDefecto) y c.almacen.guardar(clave, valor): datos compartidos.
// Devuelve datos, un texto, o { estado: 400, datos: { error: '…' } }.
module.exports = {
  'GET /api/estado': async () => ({ bien: true }),
};
