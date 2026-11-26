# Multi-stage Dockerfile for Life Simulator Frontend
# Stage 1: Build stage
FROM node:22-alpine AS builder
WORKDIR /app

# Enable pnpm via corepack, pinned to the version in frontend/.mise.toml for reproducible builds
RUN corepack enable && corepack prepare pnpm@10.34.3 --activate

# Copy dependency manifests first for layer caching
COPY package.json pnpm-lock.yaml ./

# Install dependencies (frozen lockfile)
RUN pnpm install --frozen-lockfile

# Copy application source code
COPY . .

# Allow overriding API base URL at build time for standalone cloud deployments
ARG VITE_LIFE_SIMULATOR_API_BASE_URL=/api/v1
ENV VITE_LIFE_SIMULATOR_API_BASE_URL=${VITE_LIFE_SIMULATOR_API_BASE_URL}

# Build production assets (Vite outputs to dist/)
RUN pnpm run build

# Stage 2: Lightweight Nginx runner
FROM nginx:1.27-alpine AS runner
WORKDIR /usr/share/nginx/html

# Clean default static assets
RUN rm -rf ./*

# Copy compiled static assets from builder stage
COPY --from=builder /app/dist .

# Copy custom Nginx template (rendered at container startup from PORT and API_UPSTREAM)
COPY nginx.conf /etc/nginx/templates/default.conf.template

ENV PORT=80 \
    API_UPSTREAM=http://backend:8080 \
    NGINX_ENVSUBST_FILTER="^(PORT|API_UPSTREAM)$"

# Setup non-root permissions for Nginx Alpine and envsubst template rendering
RUN touch /var/run/nginx.pid && \
    chown -R nginx:nginx /var/run/nginx.pid /var/cache/nginx /usr/share/nginx/html /etc/nginx/conf.d /etc/nginx/templates

USER nginx

EXPOSE 80

# Health check
HEALTHCHECK --interval=30s --timeout=3s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:${PORT:-80}/ || exit 1

CMD ["nginx", "-g", "daemon off;"]
