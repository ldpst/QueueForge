package com.ldpst.queueforge.notification.model;

import java.time.Instant;

public record TelegramLinkView(String url, Instant expiresAt) { }
