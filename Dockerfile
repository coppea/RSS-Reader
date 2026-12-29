# Stage 1: Build shared, server, and web
FROM node:24-alpine AS builder
WORKDIR /app

COPY package.json package-lock.json ./
COPY shared/package.json ./shared/
COPY server/package.json ./server/
COPY web/package.json ./web/

RUN --mount=type=cache,target=/root/.npm \
    npm ci --no-audit --no-fund

COPY shared ./shared
COPY server ./server
COPY web ./web

RUN npm run build

# Stage 2: Minimal production runtime (zero native C++ addons thanks to node:sqlite)
FROM node:24-alpine AS runner
WORKDIR /app

ENV NODE_ENV=production \
    PORT=3000 \
    DATA_DIR=/app/data

COPY package.json package-lock.json ./
COPY shared/package.json ./shared/
COPY server/package.json ./server/
COPY web/package.json ./web/

RUN --mount=type=cache,target=/root/.npm \
    npm ci --omit=dev --workspace=server --workspace=shared --no-audit --no-fund \
    && rm -rf \
      web/package.json \
      /usr/local/lib/node_modules/npm \
      /usr/local/lib/node_modules/corepack \
      /usr/local/bin/npm \
      /usr/local/bin/npx \
      /usr/local/bin/corepack \
      /opt/yarn* \
      /tmp/*

COPY --from=builder /app/shared/dist ./shared/dist
COPY --from=builder /app/server/dist ./server/dist
COPY --from=builder /app/web/dist ./web/dist

RUN mkdir -p /app/data

EXPOSE 3000

CMD ["node", "server/dist/index.js"]
