# syntax=docker/dockerfile:1
# Empty unless the build passes the repository .git as the "git" context.
FROM scratch AS git

FROM node:24-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG RELEASE_VERSION=""
ARG GIT_COMMIT=""
# Commit shown in the app: GIT_COMMIT (CI) or the repository's .git, given as the "git" build context
# by docker-compose.yml. Without either, the version shows "-dev".
RUN --mount=type=bind,from=git,target=/git \
    if [ -z "$GIT_COMMIT" ] && [ -f /git/HEAD ]; then \
      head=$(cat /git/HEAD); \
      case "$head" in \
        ref:*) ref=${head#ref: }; \
               if [ -f "/git/$ref" ]; then GIT_COMMIT=$(cat "/git/$ref"); \
               elif [ -f /git/packed-refs ]; then GIT_COMMIT=$(grep " $ref\$" /git/packed-refs | cut -d' ' -f1); fi ;; \
        *) GIT_COMMIT=$head ;; \
      esac; \
    fi; \
    echo "$GIT_COMMIT" | cut -c1-7 > /tmp/commit
RUN GIT_COMMIT=$(cat /tmp/commit) npm run build

FROM nginx:1.29-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /src/dist /usr/share/nginx/html
EXPOSE 80
