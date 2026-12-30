"""Mi Áp  1: calcula el resumen de una lista de números."""
import sys

from calculos import resumen


def main(argumentos):
    try:
        numeros = [float(a) for a in argumentos] or [4, 8, 15, 16, 23, 42]
    except ValueError:
        print("Escribe solo números, separados por espacios.")
        return 2
    for nombre, valor in resumen(numeros).items():
        print(f"{nombre}: {valor:g}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
