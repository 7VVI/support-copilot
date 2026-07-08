package com.hmoob.supportcopilot.reflection;

import com.hmoob.supportcopilot.domain.dto.ReflectionResult;

public interface ReflectionStrategy {

    ReflectionResult evaluate(ReflectionInput input);

    String strategyName();
}
