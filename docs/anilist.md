# Conectar AniList

AniList pide que cada app esté registrada. Se hace una vez y el mismo número sirve para todos tus dispositivos.

1. Entra en <https://anilist.co/settings/developer> con tu cuenta y crea una aplicación nueva.
2. Ponle un nombre (por ejemplo, *Lumbre*) y, en **Redirect URL**, pega `https://anilist.co/api/v2/oauth/pin`.
3. En Lumbre, abre **Manga → Mi lista → AniList** y escribe el **ID** (el número). El *secret* no hace falta: no lo compartas.
4. Pulsa **Abrir AniList**, autoriza y pega en Lumbre el código largo que aparece.

El acceso dura un año; después Lumbre pedirá que lo repitas. Se guarda solo en ese dispositivo.
AniList no permite limitar los permisos: quien tenga ese código puede cambiar tu lista, así que no lo compartas.

## Qué hace

- Lo que lees en Lumbre sube a AniList, y lo que otra app apunta en AniList se marca como leído en Lumbre.
- Nunca rebaja lo que ya hay en AniList.
- Solo participan los mangas enlazados. Se enlazan solos si el título coincide por completo; si no, se eligen a mano en su ficha.
- AniList cuenta capítulos enteros. Si una fuente numera cada temporada desde 1, el progreso puede no cuadrar.
