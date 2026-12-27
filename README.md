# Lumi Baby Monitor

**Version / Версия: 1.0.37**

Lumi Baby turns two compatible devices into a family baby monitor: one device works as the **Child Camera**, while another acts as the **Parent Monitor**.

Lumi Baby превращает два совместимых устройства в семейную видеоняню: одно устройство работает как **детская камера**, второе — как **родительский монитор**.

- **Live app / Приложение:** https://rmasinev24.github.io/Lumi-Baby-Monitor/
- **Source code / Исходный код:** https://github.com/rmasinev24/Lumi-Baby-Monitor

---

## Возможности / Features

### 1. Роли устройств / Device roles
- **Детская камера / Child Camera** — запускает камеру и микрофон устройства рядом с ребёнком.
- **Родительский монитор / Parent Monitor** — показывает видео, воспроизводит звук и предоставляет удалённое управление камерой.

### 2. Подключение / Connection
- **Напрямую / Direct WebRTC:** рекомендуемый способ, когда оба устройства находятся в одной сети Wi‑Fi. Metered Realtime используется для обмена сигналами, необходимыми для установки соединения (SDP/ICE); видео и звук передаются напрямую между устройствами.
- **Через интернет / Cloudflare SFU:** альтернативный способ, если прямое соединение не подходит. Медиа передаются через Cloudflare Realtime SFU.
- Временный код сопряжения состоит из 8 символов, действует 5 минут и становится недействительным после успешного подключения.
- Создание и сканирование QR-кода для сопряжения.

### 3. Видео и звук / Video and audio
- Трансляция видео с детской камеры и звука с её микрофона.
- Двусторонняя аудиосвязь: родитель может включить свой микрофон.
- Выбор качества видео: 480p, 720p или 1080p.
- Переключение между передней и задней камерами.
- Picture-in-Picture (PiP) и полноэкранный режим.
- Night Vision: выключен, ручной и автоматический режимы улучшения видимости в темноте. На детской камере обработанное изображение отправляется родительскому монитору в обоих режимах подключения. Обработанное видео отправляется родительскому монитору в обоих режимах подключения.
- Управление фонариком камеры на устройствах, которые поддерживают эту функцию.

### 4. Удалённое управление / Remote controls
- Переключение камеры с родительского устройства.
- Включение и выключение микрофона детской камеры.
- Изменение качества видео с родительского монитора.
- **Кнопка «Затемнить экран» в блоке «Камера и звук»:** родитель может погасить экран устройства рядом с ребёнком; касание затемнённого экрана на самой камере возвращает изображение.
- В режиме прямого соединения команды управления передаются по WebRTC DataChannel. В режиме Cloudflare команды затемнения доставляются через защищённый по коду сопряжения канал Worker.

### 5. Интерфейс и дополнительные функции / UI and additional features
- Отдельный выбор роли и способа подключения.
- Светлая и тёмная темы.
- Установка как Progressive Web App (PWA) на поддерживаемых устройствах.
- Панель состояния камеры, микрофона и подключения.
- Адаптивный интерфейс для телефонов, планшетов и компьютеров.
- Локальное затемнение экрана детской камеры с возможностью быстро вернуть изображение касанием.

---

## Поддерживаемые платформы / Supported platforms

Lumi Baby is a browser-based Progressive Web App designed for modern browsers on iOS, Android, and desktop operating systems. Actual availability of PiP, background operation, camera switching, and torch control depends on the browser, operating system, permissions, and device hardware.

Lumi Baby — веб-приложение формата PWA для современных браузеров iOS, Android и настольных систем. Возможности PiP, работы в фоне, переключения камер и фонарика зависят от браузера, операционной системы, разрешений и оборудования.

## Архитектура / Architecture

- **Direct mode:** WebRTC peer-to-peer media. Metered Realtime provides signaling for SDP/ICE exchange; it is not the media relay.
- **Cloudflare mode:** Cloudflare Worker and Durable Objects manage temporary pairing rooms; Cloudflare Realtime SFU relays audio/video.
- The production Worker is deployed separately from the static PWA. Its deployment configuration is in `wrangler.toml` and `.github/workflows/deploy-sfu-worker.yml`.
- Credentials are stored in GitHub Actions secrets/variables and Cloudflare Worker secrets. Never commit secret values or paste them into issues or chat.

## Local development and checks

Requirements: Node.js 20+ for the PWA checks; Node.js 22 is used by the Worker deployment workflow.

```bash
node --test tests/*.test.js
node --check local-app.js
node --check backend/server.js
node --check cloudflare-worker/worker.js
node --check sw.js
```

The PWA is published through GitHub Pages. The Cloudflare Worker is deployed by GitHub Actions when its source or Wrangler configuration changes.

## Важное замечание / Important notice

Lumi Baby is an additional monitoring aid, not a replacement for adult supervision or a certified medical or safety device. Always keep the child under appropriate adult supervision and verify the connection before relying on the monitor.

Lumi Baby — дополнительное средство наблюдения, а не замена присмотру взрослого или сертифицированному медицинскому/защитному устройству. Всегда обеспечивайте надлежащий присмотр за ребёнком и проверяйте соединение перед использованием.
