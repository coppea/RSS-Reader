# Stage 1: Build shared, server (esbuild-bundled), and web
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

# Stage 2: Ultra-minimal Alpine + dynamically linked Node 24 runtime (zero npm/corepack/node_modules)
FROM alpine:3.23 AS runner
WORKDIR /app

ENV NODE_ENV=production \
    PORT=3000 \
    DATA_DIR=/app/data

RUN apk add --no-cache nodejs ca-certificates-bundle \
    && mkdir -p /app/data

COPY package.json ./
COPY --from=builder /app/server/dist ./server/dist
COPY --from=builder /app/web/dist ./web/dist

EXPOSE 3000

CMD ["node", "server/dist/index.js"]
