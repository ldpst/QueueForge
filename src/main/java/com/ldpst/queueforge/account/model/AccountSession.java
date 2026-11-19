package com.ldpst.queueforge.account.model;

import java.io.Serializable;
import java.util.UUID;

public record AccountSession(UUID id, long authVersion) implements Serializable { }
