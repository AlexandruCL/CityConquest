FROM node:24-bookworm-slim AS build
WORKDIR /src
COPY package*.json ./
RUN npm ci
COPY . .
ARG VITE_LEDGER_PROPOSALS=false
ARG VITE_LEDGER_MATCH_CONTROL=false
ARG VITE_MAP_STYLE
RUN npm run build

FROM nginx:alpine
COPY --from=build /src/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
