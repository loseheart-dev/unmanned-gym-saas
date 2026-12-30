package com.hiking.gymsaas.maintenance.model.vo;

import com.hiking.gymsaas.maintenance.model.dto.Edit;
import java.util.List;
import java.util.UUID;

public record Preview(UUID batchId, List<Edit> changes, boolean applied) {}
