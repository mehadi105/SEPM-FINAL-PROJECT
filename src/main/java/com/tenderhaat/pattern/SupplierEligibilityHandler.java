package com.tenderhaat.pattern;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.pattern.BidValidationContext.BidValidationOperation;

public class SupplierEligibilityHandler extends AbstractBidValidationHandler {

    @Override
    protected void doValidate(BidValidationContext context) {
        User seller = context.sellerUser();
        Organization supplierOrg = context.supplierOrg();
        Tender tender = context.tender();

        if (seller == null || !seller.isActive()) {
            throw ApiException.forbidden("Active seller account is required");
        }
        boolean hasSellerRole = seller.getRoles().stream()
            .map(Role::getName)
            .anyMatch(SecurityRoles.SELLER::equalsIgnoreCase);
        if (!hasSellerRole) {
            throw ApiException.forbidden("Seller role is required to manage bids");
        }
        if (supplierOrg == null
            || (supplierOrg.getOrgType() != OrgType.SUPPLIER && supplierOrg.getOrgType() != OrgType.BOTH)) {
            throw ApiException.forbidden("Supplier organization membership is required");
        }
        if (tender != null && tender.getBuyerOrg() != null
            && supplierOrg.getId() != null
            && supplierOrg.getId().equals(tender.getBuyerOrg().getId())) {
            throw ApiException.forbidden("Purchasing organization cannot submit a bid on its own tender");
        }

        if (context.operation() == BidValidationOperation.UPDATE
            || context.operation() == BidValidationOperation.WITHDRAW) {
            Bid existing = context.existingBid();
            if (existing == null || existing.getSupplierOrg() == null
                || existing.getSupplierOrg().getId() == null
                || !existing.getSupplierOrg().getId().equals(supplierOrg.getId())) {
                throw ApiException.forbidden("Only the owning supplier organization can modify or withdraw this bid");
            }
        }
    }
}
