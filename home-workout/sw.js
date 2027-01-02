/* 홈트 운동 — 서비스 워커
   범위: /mochi-ai-friend/home-workout/
   앱 껍데기(HTML·manifest·아이콘)만 캐시해 첫 화면을 바로 열고 오프라인에서도 실행되게 해요.
   영상은 IndexedDB(home-workout-db)에만 저장되며 여기서는 건드리지 않아요. */

const SW_VERSION = 'v1';
const CACHE_NAME = 'home-workout-shell-' + SW_VERSION;
const BASE = new URL('./', self.location.href).href; // .../home-workout/
const SCOPE_PATH = new URL(BASE).pathname;
const INDEX_URL = BASE + 'index.html';

const SHELL = [
  './',
  './index.html',
  './manifest.json',
  './icon-192.png',
  './icon-512.png',
  './icon.svg'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches
      .open(CACHE_NAME)
      .then((cache) => cache.addAll(SHELL.map((u) => new Request(new URL(u, self.location.href).href, { cache: 'reload' }))))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) =>
        Promise.all(
          keys
            .filter((key) => key.startsWith('home-workout-shell-') && key !== CACHE_NAME)
            .map((key) => caches.delete(key))
        )
      )
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;

  let url;
  try {
    url = new URL(req.url);
  } catch (e) {
    return;
  }
  if (url.origin !== self.location.origin) return;
  if (!url.pathname.startsWith(SCOPE_PATH)) return;

  // 화면 이동(HTML)은 네트워크 우선 → 실패하면 캐시된 index.html
  if (req.mode === 'navigate' || req.destination === 'document') {
    event.respondWith(
      fetch(req)
        .then((res) => {
          if (res && res.ok) {
            const copy = res.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(INDEX_URL, copy)).catch(() => {});
          }
          return res;
        })
        .catch(() =>
          caches.match(INDEX_URL).then((cached) => cached || caches.match(BASE)).then((cached) => cached || Response.error())
        )
    );
    return;
  }

  // 나머지 껍데기 파일(manifest·아이콘)은 캐시 우선 → 없으면 네트워크
  event.respondWith(
    caches.match(req).then((cached) => {
      if (cached) return cached;
      return fetch(req).then((res) => {
        if (res && res.ok && res.type === 'basic') {
          const copy = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(req, copy)).catch(() => {});
        }
        return res;
      });
    })
  );
});
