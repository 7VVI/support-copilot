package com.hmoob.supportcopilot.reflection;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import lombok.Data;

import java.util.List;

@Data
public class ReflectionInput {
    private String userQuery;
    private List<DocChunk> ragContext;
    private String draftAnswer;
}
