# Stage 1: Build server (esbuild-bundled)
FROM node:24-alpine AS builder
WORKDIR /app

COPY package.json package-lock.json ./
COPY server/package.json ./server/

RUN --mount=type=cache,target=/root/.npm \
    npm ci --no-audit --no-fund

COPY server ./server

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

EXPOSE 3000

CMD ["node", "server/dist/index.js"]
