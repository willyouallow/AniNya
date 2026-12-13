# `:core:designsystem`

Дизайн-система **AniNya** (Material 3 Expressive + OLED):

- `AniNyaTheme` — чистый OLED-чёрный (`#09090D`) и мягкий тёмный режим, лавандовый акцент (`#C4B5FD`), янтарь для маркеров опенинга (`#F59E0B`).
- `DynamicPosterTheme` — плавная анимация акцентов и фонов карточки тайтла под доминирующий цвет постера.
- `AniNyaComponents` — `AniNyaBrandLogo`, `NetworkShieldBadge`, `AniNyaWatchPillButton`, `RatingPill`.
- `SharedTransitionLocals` — `LocalAniNyaSharedTransitionScope`, `LocalAniNyaAnimatedVisibilityScope` и `Modifier.aninyaSharedPoster(animeId)` для плавных Shared Element переходов постеров между Главной, Каталогом и Карточкой тайтла.
