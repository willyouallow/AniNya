# `:provider:aniliberty`

Нативный провайдер открытого API **AniLiberty** (`aniliberty.top/api/v1`), работающий из коробки в обоих флейворах (`full` и `store`):

- `AniLibertyApi` — последние релизы, каталог с фильтрами, поиск (`/app/search/releases`), расписание недели (`/anime/schedule/week`) и карточка релиза с эпизодами, HLS (`480p`/`720p`/`1080p`), таймкодами `opening`/`ending`, а также `shikimoriId` / `malId`.
- `AniLibertyProvider` — адаптер к единому контракту `:provider:api`.
- Пользовательские сообщения берутся из общих ресурсов. Идентификаторы и исходные названия в ответах API сохраняются.
