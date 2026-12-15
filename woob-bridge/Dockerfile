# Woob bridge: signs in to bank websites with Woob (https://woob.tech) for the backend.
FROM python:3.13-slim

# Woob and its bank modules, from the same commit of https://gitlab.com/woob/woob. Modules follow the
# banks' websites: to pick up fixes, set a newer commit and run `docker compose build woob`.
ARG WOOB_REF=45672f722f38be718f3637030734c6a18638dd86
ADD https://gitlab.com/woob/woob/-/archive/${WOOB_REF}/woob-${WOOB_REF}.tar.gz /tmp/woob.tar.gz
RUN mkdir /opt/woob && tar -xzf /tmp/woob.tar.gz -C /opt/woob --strip-components=1 \
    && pip install --no-cache-dir /opt/woob \
    && rm -rf /tmp/woob.tar.gz /opt/woob/tests /opt/woob/docs \
    && useradd --uid 10002 --no-create-home --shell /usr/sbin/nologin woob

WORKDIR /app
COPY bridge.py .
ENV WOOB_MODULES_PATH=/opt/woob/modules PYTHONUNBUFFERED=1 HOME=/tmp
USER woob
EXPOSE 8090
HEALTHCHECK --interval=30s --timeout=5s CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8090/health')"
CMD ["python", "bridge.py"]
