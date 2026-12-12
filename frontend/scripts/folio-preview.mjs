import { createServer } from 'vite';
const id = (i) => 'b2734191-3c35-41a2-9390-' + String(i).padStart(12, '0');
const date = (i) => new Date(Date.now() - i * 4680000).toISOString();
const base = {
  createdAt: date(15),
  updatedAt: date(2),
  version: 1,
  errorCode: null,
  errorMessage: null,
};
const categories = ['城市与建筑', '阅读笔记', '田野调查'].map((name, i) => ({
  ...base,
  id: id(i + 1),
  name,
  description: ['公共空间、步行与街区更新', '非虚构写作与设计方法', '河岸观察与访谈记录'][i],
  descriptionPresent: true,
  documentCount: 2,
  readyDocumentCount: 2,
  memoCount: 1,
  chunkCount: 48,
}));
const docs = [
  '街道的尺度与城市生活.pdf',
  '如何阅读一本书 · 主题阅读',
  '苏州河沿岸步行观察.md',
  '街区更新案例集 2026.pdf',
  '设计中的设计 · 摘录.txt',
  '访谈提纲与记录方法.docx',
].map((title, i) => ({
  ...base,
  id: id(10 + i),
  categoryName: categories[i % 3].name,
  categoryId: id((i % 3) + 1),
  title,
  sourceType: i === 1 ? 'WEB' : 'UPLOAD',
  status: 'READY',
  fileName: title,
  fileExtension: null,
  mimeType: null,
  fileSize: 184000,
  sourceUrl: i === 1 ? 'https://example.invalid/reading' : null,
  finalUrl: null,
  charCount: 8000,
  chunkCount: 24,
  embeddingModel: null,
  embeddingDimensions: null,
  processingAttempts: 1,
  processedAt: null,
  createdAt: date(i + 1),
  updatedAt: date(i + 1),
}));
const memos = [
  '比较两个街区的树荫覆盖率，记录午后行人的停留位置。',
  '下次读书会讨论主题阅读，带上上次的对照表。',
  '周六上午去河岸复访。',
].map((content, i) => ({
  ...base,
  id: id(30 + i),
  categoryName: categories[i].name,
  categoryId: id(1 + i),
  content,
  recordedAt: date(i + 1),
  kind: null,
  validFrom: null,
  validUntil: null,
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID',
  processingStatus: 'READY',
  chunkCount: 1,
  organizeStatus: 'DONE',
}));
const server = await createServer({
  server: { host: '127.0.0.1', port: 5179, strictPort: true, open: false },
  plugins: [
    {
      name: 'local-fixtures',
      enforce: 'pre',
      configResolved(config) {
        // No API fallback, even for an unrecognised fixture path.
        config.server.proxy = undefined;
      },
      configureServer(s) {
        s.middlewares.use((req, res, next) => {
          const { pathname, searchParams: q } = new URL(req.url, 'http://localhost');
          if (!pathname.startsWith('/api') && !pathname.startsWith('/actuator')) return next();
          res.setHeader('Content-Type', 'application/json');
          if (pathname === '/api/session')
            return res.end(JSON.stringify({ authenticated: true, mode: 'local' }));
          const [name, key, sub] = pathname.slice(8).split('/');
          if (name === 'chat' && req.method === 'POST') {
            if (pathname.endsWith('/messages')) {
              const sources = [
                {
                  rank: 1,
                  chunkId: id(60),
                  documentId: id(10),
                  documentTitle: docs[0].title,
                  categoryName: categories[0].name,
                  chunkIndex: 0,
                  content: '在街角停留的时间，往往比经过的人数更能说明一个公共空间如何被使用。',
                  similarity: 0.92,
                  sourceType: 'UPLOAD',
                },
              ];
              res.setHeader('Content-Type', 'text/event-stream');
              return res.end(
                [
                  ['sources', { sources }],
                  [
                    'delta',
                    {
                      text: '示例回答 · 可以记录行人在街角的**停留时间**，并与经过人数一起比较。[1]',
                    },
                  ],
                  ['done', {}],
                ]
                  .map(
                    ([name, data]) => 'event: ' + name + '\ndata: ' + JSON.stringify(data) + '\n\n',
                  )
                  .join(''),
              );
            }
            return res.end(
              JSON.stringify({
                success: true,
                code: 'OK',
                message: null,
                details: null,
                data: {
                  id: id(91),
                  categoryIds: [id(1)],
                  title: '街道观察',
                  createdAt: date(0),
                  updatedAt: date(0),
                },
              }),
            );
          }
          let items = { categories, documents: docs, memos }[name] ?? [];
          if (name === 'categories')
            items = items.filter((c) => c.name.includes(q.get('keyword') || ''));
          if (name === 'memos')
            items = items.filter((m) => m.content.includes(q.get('keyword') || ''));
          if (name === 'documents')
            items = items.filter(
              (d) =>
                (!q.get('status') || d.status === q.get('status')) &&
                (!q.get('categoryId') || d.categoryId === q.get('categoryId')) &&
                d.title.includes(q.get('keyword') || ''),
            );
          if (sub === 'chunks')
            items = [
              {
                id: id(60),
                documentId: key,
                chunkIndex: 0,
                headingPath: '第二章 / 街道',
                content: '在街角停留的时间，往往比经过的人数更能说明一个公共空间如何被使用。',
                charCount: 36,
                embeddingModel: null,
                embeddingDimensions: null,
              },
            ];
          let data =
            sub === 'facts'
              ? []
              : key && !sub
                ? items.find((x) => x.id === key)
                : { items, total: items.length, limit: 20, page: 1 };
          if (req.method !== 'GET') {
            res.statusCode = 400;
            return res.end(
              JSON.stringify({
                details: null,
                success: false,
                code: 'DEMO',
                message: '本地预览仅供浏览',
              }),
            );
          }
          res.end(
            JSON.stringify({ data, details: null, success: true, code: 'OK', message: null }),
          );
        });
      },
    },
  ],
});
await server.listen();
server.printUrls();
