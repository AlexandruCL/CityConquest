FROM node:24-bookworm-slim AS build
WORKDIR /src
COPY web/package*.json ./
RUN npm ci
COPY web/ .
# the saved live agent run, for the Agent panel's "Load saved run" (demo fallback)
COPY alex/demo/agent-run public/demo/agent-run
ARG VITE_LEDGER_PROPOSALS=false
ARG VITE_LEDGER_MATCH_CONTROL=true
ARG VITE_MAP_STYLE
RUN npm run build

FROM nginx:alpine
COPY --from=build /src/dist /usr/share/nginx/html
COPY web/nginx.conf /etc/nginx/conf.d/default.conf
