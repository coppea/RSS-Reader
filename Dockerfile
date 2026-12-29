# Stage 1: Build shared, server, and web
FROM node:24-slim AS builder
WORKDIR /app

COPY package.json ./
COPY shared/package.json ./shared/
COPY server/package.json ./server/
COPY web/package.json ./web/

RUN npm install

COPY shared ./shared
COPY server ./server
COPY web ./web

RUN npm run build

# Stage 2: Minimal production runtime (zero native C++ addons needed thanks to node:sqlite)
FROM node:24-slim AS runner
WORKDIR /app

ENV NODE_ENV=production \
    PORT=3000 \
    DATA_DIR=/app/data

COPY package.json ./
COPY shared/package.json ./shared/
COPY server/package.json ./server/
COPY web/package.json ./web/

RUN npm install --omit=dev && npm cache clean --force

COPY --from=builder /app/shared/dist ./shared/dist
COPY --from=builder /app/server/dist ./server/dist
COPY --from=builder /app/web/dist ./web/dist

RUN mkdir -p /app/data

EXPOSE 3000

CMD ["node", "server/dist/index.js"]
