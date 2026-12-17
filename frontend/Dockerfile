FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build
FROM nginx:stable-alpine
COPY nginx.conf /etc/nginx/nginx.conf
COPY --from=build --chown=nginx:nginx /src/dist /srv/transit
USER nginx
EXPOSE 8443
ENTRYPOINT ["nginx","-g","daemon off;"]
