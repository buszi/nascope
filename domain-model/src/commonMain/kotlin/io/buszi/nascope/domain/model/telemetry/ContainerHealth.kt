package io.buszi.nascope.domain.model.telemetry

/** The result of a container's healthcheck, as Docker (and Podman) report it for a running container. */
enum class ContainerHealth { Healthy, Unhealthy, Starting }
