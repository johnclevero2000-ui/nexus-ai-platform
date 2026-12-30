const CLAVE = 'movimientos';
let filas = leer();

function leer() {
  try {
    return JSON.parse(localStorage.getItem(CLAVE)) || [];
  } catch (e) {
    return [];
  }
}

function guardar() {
  try {
    localStorage.setItem(CLAVE, JSON.stringify(filas));
  } catch (e) {
    console.warn('No se pudo guardar', e.message);
  }
}

function pintar() {
  const lista = document.getElementById('lista');
  lista.replaceChildren(...filas.map((f, i) => {
    const li = document.createElement('li');
    const texto = document.createElement('span');
    texto.textContent = f.nombre + ': ' + f.importe.toFixed(2);
    const quitar = document.createElement('button');
    quitar.textContent = 'Quitar';
    quitar.addEventListener('click', () => {
      filas.splice(i, 1);
      guardar();
      pintar();
    });
    li.append(texto, quitar);
    return li;
  }));
  document.getElementById('total').textContent = total(filas).toFixed(2);
}

document.getElementById('nuevo').addEventListener('submit', (e) => {
  e.preventDefault();
  const nombre = document.getElementById('nombre').value.trim();
  const importe = Number(document.getElementById('importe').value);
  if (!nombre || !Number.isFinite(importe)) return;
  filas.push({ nombre, importe });
  guardar();
  pintar();
  e.target.reset();
});

document.getElementById('exportar').addEventListener('click', () => {
  const enlace = document.createElement('a');
  enlace.href = URL.createObjectURL(new Blob([csv(filas)], { type: 'text/csv' }));
  enlace.download = 'movimientos.csv';
  enlace.click();
});

pintar();
