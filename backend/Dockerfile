FROM node:22-alpine

ENV NODE_ENV=production
WORKDIR /app

COPY package.json ./
COPY src ./src
COPY scripts ./scripts

RUN mkdir -p /app/data /app/secrets && chown -R node:node /app
USER node

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${PORT:-8080}/health >/dev/null || exit 1

CMD ["node", "--disable-warning=ExperimentalWarning", "src/server.mjs"]
