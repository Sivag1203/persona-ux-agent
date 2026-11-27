FROM node:24-alpine
WORKDIR /app
COPY package.json server.mjs ./
COPY site ./site
USER node
EXPOSE 8081
HEALTHCHECK --interval=10s --timeout=3s --retries=5 CMD wget -qO- http://127.0.0.1:8081/health || exit 1
CMD ["node", "server.mjs"]
