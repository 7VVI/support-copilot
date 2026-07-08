package com.hmoob.supportcopilot.rag.retrieval;

import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;

import java.util.List;

public interface VectorRetrievalService {

    List<DocChunk> retrieve(String query, BusinessDomainEnum domain, int topK);
}
