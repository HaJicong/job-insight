package com.jobinsight.backend.service;

import com.jobinsight.backend.mapper.SystemMapper;
import com.jobinsight.backend.mock.MockDataStore;
import com.jobinsight.backend.model.OperationLogRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class OperationLogService {
    private static final Logger log = LoggerFactory.getLogger(OperationLogService.class);

    private final SystemMapper systemMapper;
    private final MockDataStore mockDataStore;

    public OperationLogService(SystemMapper systemMapper, MockDataStore mockDataStore) {
        this.systemMapper = systemMapper;
        this.mockDataStore = mockDataStore;
    }

    public void record(OperationLogRecord record) {
        if (mockDataStore.mockEnabled()) {
            mockDataStore.recordOperation(record);
            return;
        }
        try {
            systemMapper.insertOperationLog(record);
        } catch (RuntimeException ex) {
            log.warn("Failed to write operation log for path {}.", record.getRequestPath(), ex);
            if (mockDataStore.mockEnabled()) {
                mockDataStore.recordOperation(record);
            }
        }
    }
}
