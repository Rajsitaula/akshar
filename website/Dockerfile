FROM node:22-bookworm-slim AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund

FROM deps AS builder
COPY . .
RUN npm run build

FROM node:22-bookworm-slim AS prod-deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --omit=dev --no-audit --no-fund

# The /api/v1 service. It ships in the same image as the site, so both are promoted and rolled back
# as one digest; Compose runs it as a second service. Cross-compiled, so no emulation is needed.
FROM --platform=$BUILDPLATFORM golang:1.22-bookworm AS api
WORKDIR /src
ENV GOTOOLCHAIN=local CGO_ENABLED=0
COPY api/go.mod api/go.sum ./
RUN --mount=type=cache,target=/go/pkg/mod go mod download
COPY api/ ./
ARG TARGETOS
ARG TARGETARCH
RUN --mount=type=cache,target=/go/pkg/mod \
  GOOS=${TARGETOS:-linux} GOARCH=${TARGETARCH:-amd64} go build -trimpath -ldflags="-s -w" -o /out/akshar-api ./cmd/akshar-api

FROM node:22-bookworm-slim AS runner
WORKDIR /app
ENV NODE_ENV=production PORT=3000 HOST=0.0.0.0 BODY_SIZE_LIMIT=4M
COPY --from=prod-deps /app/node_modules ./node_modules
COPY --from=builder /app/build ./build
COPY --from=builder /app/db ./db
COPY --from=builder /app/scripts/start-container.mjs ./scripts/start-container.mjs
COPY --from=builder /app/scripts/shrota-asr.mjs ./scripts/shrota-asr.mjs
COPY package.json ./
COPY --from=api /out/akshar-api /app/bin/akshar-api
# Go reads the system roots for OAuth, SMTP and Turnstile; the slim base may not ship them.
COPY --from=api /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
RUN install -d -o 10001 -g 10001 -m 0700 /var/lib/akshar/voice
USER node
EXPOSE 3000
HEALTHCHECK --interval=10s --timeout=5s --start-period=20s --retries=6 \
  CMD ["node","-e","fetch('http://127.0.0.1:3000/api/health').then(r=>{if(!r.ok)process.exit(1)}).catch(()=>process.exit(1))"]
CMD ["node","scripts/start-container.mjs"]
