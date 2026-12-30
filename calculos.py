"""Cálculos sin entrada ni salida, para poder probarlos."""


def media(numeros):
    if not numeros:
        raise ValueError("hace falta al menos un número")
    return sum(numeros) / len(numeros)


def resumen(numeros):
    return {
        "cantidad": len(numeros),
        "suma": sum(numeros),
        "media": media(numeros),
        "mayor": max(numeros),
    }
