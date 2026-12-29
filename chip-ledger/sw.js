/* 송이네 키오스크 — 최소 Service Worker
   범위: /mochi-ai-friend/chip-ledger/
   따로 캐시하지 않고 항상 네트워크에서 최신 파일을 받아요(수정 즉시 반영).
   앱의 기록은 localStorage에만 저장되며 여기서는 건드리지 않아요.
*/
self.addEventListener('install', function () {
  self.skipWaiting();
});

self.addEventListener('activate', function (event) {
  event.waitUntil(self.clients.claim());
});

self.addEventListener('fetch', function (event) {
  if (event.request.method !== 'GET') return;
  event.respondWith(fetch(event.request));
});
