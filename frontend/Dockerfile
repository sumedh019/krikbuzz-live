FROM node:24-alpine AS build
WORKDIR /build
COPY package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY index.html tsconfig.json vite.config.ts ./
COPY src src
RUN npm run build && chmod -R a+rX dist

FROM nginx:stable-alpine
COPY --chmod=0444 nginx.conf /etc/nginx/nginx.conf
COPY --from=build /build/dist /app
USER nginx
EXPOSE 8443
HEALTHCHECK --interval=15s --timeout=4s --retries=3 \
    CMD wget -Y off -q -T 3 -O /dev/null http://127.0.0.1:8091/index.html || exit 1
ENTRYPOINT ["nginx","-g","daemon off;"]
