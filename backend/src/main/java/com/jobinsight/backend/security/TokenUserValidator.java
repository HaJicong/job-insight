package com.jobinsight.backend.security;

import com.jobinsight.backend.config.AppProperties;
import com.jobinsight.backend.mapper.SystemMapper;
import com.jobinsight.backend.model.UserAccount;
import org.springframework.stereotype.Service;

@Service
public class TokenUserValidator {
    private final AppProperties properties;
    private final SystemMapper systemMapper;

    public TokenUserValidator(AppProperties properties, SystemMapper systemMapper) {
        this.properties = properties;
        this.systemMapper = systemMapper;
    }

    public boolean isActive(AuthUser user) {
        if (properties.getMock().isEnabled()) {
            return true;
        }
        UserAccount account = systemMapper.findUserByUsername(user.username());
        if (account == null && user.userId() != null) {
            account = systemMapper.findUserById(user.userId());
        }
        return account != null
                && account.getUserId() != null
                && account.getUserId().equals(user.userId())
                && "active".equalsIgnoreCase(account.getStatus());
    }
}
