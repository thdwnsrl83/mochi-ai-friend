/* 핸드폰사용시간 정산기 — 최소 Service Worker
   범위: /mochi-ai-friend/vacation-time/
   따로 캐시하지 않고 항상 네트워크에서 최신 파일을 받아요(수정 즉시 반영).
   앱의 기록은 localStorage(또는 연결한 구글 시트)에만 저장되며 여기서는 건드리지 않아요.
*/
var SW_VERSION = 'v3'; /* v3 (2026-12-31): 제목을 '핸드폰사용시간 정산기'로 변경 */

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
