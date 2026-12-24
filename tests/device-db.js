globalThis.LUMBRE_DB = 'prueba-' + location.hash.slice(1)
if (location.hash.startsWith('#motor')) parent.motor = parent.fakeMotor(window, 'http://suwayomi.test')
