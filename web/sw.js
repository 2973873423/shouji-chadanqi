const prefix = 'daohuo-shell-' + self.registration.scope + '-';
const cacheName = prefix + '2';
const files = ['./','./index.html','./style.css','./app.js','./worker.js','./import.js','./vendor/xlsx.full.min.js','./vendor/zxing-browser.min.js','./manifest.webmanifest','./icon.png'];
self.addEventListener('install',event => {
    event.waitUntil(caches.open(cacheName).then(cache => cache.addAll(files.map(f=>new Request(f,{cache:'reload'})))));
});
self.addEventListener('activate',event => {
    event.waitUntil(caches.keys().then(names => Promise.all(names.filter(n=>n.startsWith(prefix)&&n!==cacheName).map(n=>caches.delete(n)))).then(()=>self.clients.claim()));
});
self.addEventListener('fetch',event => {
    const url = new URL(event.request.url);
    if (event.request.method !== 'GET' || !url.href.startsWith(self.registration.scope)) return;
    event.respondWith(caches.open(cacheName).then(async cache => {
        const match = await cache.match(event.request);
        if (match) return match;
        if (event.request.mode === 'navigate' && url.pathname === new URL(self.registration.scope).pathname) return cache.match('./index.html');
        return fetch(event.request);
    }));
});
