import unittest

from calculos import media, resumen


class CalculosTest(unittest.TestCase):
    def test_media(self):
        self.assertEqual(media([2, 4, 6]), 4)

    def test_lista_vacia(self):
        with self.assertRaises(ValueError):
            media([])

    def test_resumen(self):
        self.assertEqual(resumen([1, 2, 3])["suma"], 6)


if __name__ == "__main__":
    unittest.main()
