FROM node:24-bookworm-slim AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1
COPY --from=frontend /package.json /package-lock.json ./
RUN npm ci
COPY --from=frontend /next.config.mjs /jsconfig.json ./
COPY --from=frontend /app ./app
COPY --from=frontend /components ./components
COPY --from=frontend /contexts ./contexts
COPY --from=frontend /features ./features
COPY --from=frontend /lib ./lib
COPY --from=frontend /styles ./styles
RUN npm run build && npm prune --omit=dev

FROM node:24-bookworm-slim
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1
COPY --from=build --chown=node:node /app/package.json /app/next.config.mjs ./
COPY --from=build --chown=node:node /app/node_modules ./node_modules
COPY --from=build --chown=node:node /app/.next ./.next
COPY frontend-metrics.cjs ./
USER node
EXPOSE 3000 9092
CMD ["node", "--require", "./frontend-metrics.cjs", "./node_modules/next/dist/bin/next", "start", "--hostname", "0.0.0.0"]
