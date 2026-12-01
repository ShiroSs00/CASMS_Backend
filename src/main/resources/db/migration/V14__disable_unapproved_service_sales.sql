-- Proposal-only catalog text is not operator approval to accept sales.
-- Preserve the service records and their current catalog status; close only the sales channels
-- while the description explicitly states that opening for sale is not approved.
UPDATE public."Service"
SET can_sell_independently=false,
    can_buy_onboard=false,
    can_buy_pre_cruise=false,
    updated_at=now()
WHERE (description ILIKE '%chưa duyệt mở bán%'
       OR description ILIKE '%not approved for sale%')
  AND (can_sell_independently OR can_buy_onboard OR can_buy_pre_cruise);
