const CACHE_NAME = 'maodouchat-site-v3';
const CORE_ASSETS = [
  '/',
  '/assets/style.css',
  '/assets/home.css',
  '/assets/logo.png',
  '/assets/icon-512.png',
  '/manifest.webmanifest'
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(CORE_ASSETS))
      .then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((key) => key !== CACHE_NAME).map((key) => caches.delete(key))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const request = event.request;
  if (request.method !== 'GET' || !request.url.startsWith(self.location.origin)) return;
  const path = new URL(request.url).pathname;
  // 管理后台不由站点 SW 缓存，避免离线访问 /admin 时误回首页
  if (path === '/admin' || path.startsWith('/admin/')) return;

  if (request.mode === 'navigate') {
    event.respondWith(
      fetch(request)
        .then((response) => {
          const copy = response.clone();
          if (response.ok) {
            caches.open(CACHE_NAME).then((cache) => cache.put(request, copy));
          }
          return response;
        })
        .catch(() => caches.match('/'))
    );
    return;
  }

  // 精确匹配站点 /assets/（旧实现用 includes('/assets/') 误吞 /admin/assets/*）
  const isSiteAsset = path.startsWith('/assets/');
  event.respondWith(
    caches.match(request).then((cached) => {
      // /assets/ 文件名不含版本号，改用 stale-while-revalidate，先返回缓存同时后台更新
      if (cached && isSiteAsset) {
        fetch(request).then((response) => {
          if (response.ok) {
            caches.open(CACHE_NAME).then((cache) => cache.put(request, response));
          }
        }).catch(() => {});
        return cached;
      }
      if (cached) return cached;
      return fetch(request).then((response) => {
        const copy = response.clone();
        if (response.ok && isSiteAsset) {
          caches.open(CACHE_NAME).then((cache) => cache.put(request, copy));
        }
        return response;
      }).catch(() => Response.error());
    })
  );
});
