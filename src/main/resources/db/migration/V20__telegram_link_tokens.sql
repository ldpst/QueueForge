alter table account_tokens drop constraint chk_account_token_purpose;
alter table account_tokens add constraint chk_account_token_purpose
    check (purpose in ('VERIFY_EMAIL', 'RESET_PASSWORD', 'LINK_TELEGRAM'));
