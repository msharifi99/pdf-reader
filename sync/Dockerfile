# syntax=docker/dockerfile:1
# quire-server image. Build context: sync/.  docker build -t quire-server sync
FROM rust:1-bookworm AS build
WORKDIR /src
COPY . .
RUN --mount=type=cache,target=/usr/local/cargo/registry \
    --mount=type=cache,target=/src/target \
    cargo build --release --locked -p quire-server \
 && cp target/release/quire-server /quire-server \
 && mkdir /data

FROM gcr.io/distroless/cc-debian12:nonroot
COPY --from=build /quire-server /usr/local/bin/quire-server
# Owned by the image's nonroot user (65532) so a fresh named volume is writable.
# With a bind mount, chown the host folders to 65532 or run the container as their owner.
COPY --from=build --chown=65532:65532 /data /data
ENV QUIRE_DATA=/data QUIRE_BIND=0.0.0.0:8080
VOLUME /data
EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/quire-server"]
