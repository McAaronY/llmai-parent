package com.yangyun.llmai.ai.dto;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.List;

public record RouteList(List<RouteResult> routeResult) {
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public RouteList(List<RouteResult> routeResult) {
        this.routeResult = routeResult == null ? List.of() : List.copyOf(routeResult);
    }

}
