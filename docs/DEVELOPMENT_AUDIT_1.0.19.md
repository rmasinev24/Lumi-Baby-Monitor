# Lumi Baby Monitor — технический аудит 1.0.19

Дата аудита: 2026-12-26

## Контрольные точки
- Репозиторий: rmasinev24/Lumi-Baby-Monitor
- Рабочая ветка: pre-release
- Проверенная вершина pre-release: 6794179a508f6e34933c9f86b0f17d6be151c61d
- Вершина main: 8f25f37b76e284c84557f416aefbb48310106f04
- main содержит релизный коммит Lumi Baby 1.0.19. pre-release отстаёт на два коммита, но все проверенные runtime-файлы имеют одинаковые blob SHA.
- Никакие runtime-файлы и main в рамках аудита не изменялись.

## Текущая архитектура
- PWA: index.html, styles.css, manifest.webmanifest, sw.js.
- Активный frontend: local-app.js (около 33 KB, 44 функции). Активная страница загружает local-app.js?v=1.0.19.
- QR-сопряжение передаёт WebRTC SDP через последовательные QR-фрагменты; есть ручной обмен SDP.
- WebRTC создаётся с iceServers: []. Активный frontend не использует Socket.IO.
- backend/server.js уже содержит Socket.IO signaling: создание/вход в комнаты, offer/answer/ICE relay, health/config endpoints. Комнаты хранятся в памяти процесса.
- Backend поддерживает ICE_SERVERS_JSON, но активный frontend с ним не интегрирован.
- Настройки роли сохраняются через localStorage.
- IndexedDB, AI runtime/classifier, постоянная история событий и синхронизация событий не обнаружены в активном frontend.
- В активном frontend есть QR, WebRTC, управление камерой/микрофоном, PiP/fullscreen recovery и Night Vision.
- В активном frontend не обнаружены AI Cry Detection, Sleep Intelligence, полноценный motion detector или Timeline.
- Корневой app.js — legacy-файл и не загружается активной страницей. В нём есть старые звуковые/пиксельные индикаторы; не переносить их без повторной проверки.
- sw.js precache включает ./app.js, но не активный ./local-app.js. Cache key остаётся lumi-baby-0.3.0.
- README.md всё ещё описывает версию 1.0.6 и прежний сценарий без STUN/TURN.
- В index.html около 9.4 KB встроенных стилей; внешний styles.css около 19.7 KB.
- В корне не найден package.json; тестовый harness в проверенной структуре не обнаружен.

## Приоритеты и риски

### P0 — до расширения функциональности
1. Исправить Service Worker: precache должен включать local-app.js, а не legacy app.js; ввести согласованную версию cache key и проверить upgrade/rollback.
2. Зафиксировать поведение QR/WebRTC регрессионными тестами на физических устройствах.
3. Подключить signaling backend к frontend как отдельный транспорт, сохранив QR/manual fallback до подтверждения стабильности.
4. Реализовать ICE candidate exchange и STUN/TURN-конфигурацию через backend config. TURN не считать настроенным без реальных credentials и тестов.
5. Усилить signaling: непредсказуемые одноразовые room tokens, TTL, rate limiting, валидация payload/role, ограничение origins и защита от постороннего подключения.
6. Документировать ограничения iOS/PWA: непрерывная работа камеры/микрофона и AI в фоне/при блокировке экрана не гарантируется.

### P1 — фундамент Premium-функций
1. Ввести единый Event Bus и схему событий.
2. Добавить IndexedDB как локальное хранилище истории и очередь синхронизации.
3. Создать единый repository событий с дедупликацией, timestamp, source, confidence, duration и acknowledgement.
4. Добавить управление разрешениями и уведомления там, где платформа их поддерживает.
5. По умолчанию не сохранять и не отправлять аудио на сервер; хранить метаданные событий, если пользователь явно не включил иное.

### P2 — пользовательские функции
- Smart Motion Detection: ROI, temporal smoothing, чувствительность и подавление изменений освещения.
- AI Cry Detection: локальный классификатор аудиособытий, confidence threshold, debounce/cooldown и тестовый набор звуков.
- Sleep Intelligence: приблизительные периоды сна/бодрствования по звуку и движению; не медицинская оценка и не определение клинических фаз сна.
- Lumi Sounds: player, таймер, плавное затухание, избранное, безопасный лимит громкости и лицензированные/оригинальные аудиоматериалы.

## Карта файлов для 1.0.20
| Файл | Действие | Причина |
|---|---|---|
| sw.js | Изменить | Исправить precache активного JS, cache version и обновление |
| index.html | Минимально изменить | Обновить версию/cache-busting и подключить bootstrap после подготовки модулей |
| local-app.js | Сохранить как baseline, затем постепенно декомпозировать | Содержит рабочие QR/WebRTC и recovery-сценарии; полный rewrite рискован |
| styles.css | Точечные изменения | Не переносить встроенные стили одномоментно |
| README.md | Обновить | Привести описание к 1.0.19 и актуальной архитектуре |
| backend/server.js | Изменить после тестов signaling | Безопасное сопряжение, валидация и обмен ICE |
| backend/package.json | При необходимости | Тестовые/production scripts и фиксация зависимостей |
| backend/docker-compose.yml | Проверить/изменить | Production env, healthcheck и secrets вне репозитория |
| backend/Caddyfile | Проверить | Reverse proxy для Socket.IO WebSocket и HTTPS |
| manifest.webmanifest | Проверить | Сохранить PWA identity; менять только при необходимости |
| app.js | Не удалять в первом спринте | Legacy; сначала проверить ссылки и сравнить поведение |

## Целевая структура модулей
Создавать постепенно, не переносить весь код одним коммитом:
```
src/
  core/ (app.js, event-bus.js, storage.js, settings.js)
  media/ (camera.js, audio-capture.js, webrtc.js)
  connection/ (signaling-client.js, room-session.js, ice-config.js)
  intelligence/ (motion-detector.js, cry-detector.js, audio-features.js, sleep-analyzer.js)
  events/ (event-schema.js, event-repository.js, timeline.js, notifications.js)
  sounds/ (player.js, library.js)
  ui/ (dashboard.js, components.js)
tests/ (unit/, integration/, e2e/)
```

## Спринт 1.0.20
1. Повторно проверить branch HEAD и контрольные SHA.
2. Исправить Service Worker и проверить установку/обновление PWA.
3. Добавить smoke/regression tests для QR, camera, audio tracks, DataChannel, PiP и fullscreen recovery.
4. Подключить signaling client за feature flag, не удаляя QR fallback.
5. Настроить и проверить STUN/TURN на разных сетях.
6. Провести тесты iPhone 15 Pro + iPhone 11, затем Android и desktop.
7. Только после прохождения тестов сделать signaling основным способом подключения.

## Definition of Done для 1.0.20
- QR/manual fallback продолжает работать.
- WebRTC устанавливается в локальной сети и через разные NAT при настроенном TURN.
- Переподключение не требует перезапуска обоих устройств.
- PWA обновляется без залипания старого JS; offline shell содержит активный frontend.
- PiP/fullscreen recovery и переключение камеры не регрессировали.
- Секреты TURN не находятся в клиентском коде или репозитории.
- main не изменяется; работа и тестовые коммиты остаются в pre-release.