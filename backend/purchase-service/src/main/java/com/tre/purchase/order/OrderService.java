package com.tre.purchase.order;

import static com.tre.purchase.PurchaseErrors.requireUpdated;
import static com.tre.purchase.PurchaseErrors.trim;

import com.tre.commons.api.PageResponse;
import com.tre.commons.audit.AuditWriter;
import com.tre.commons.error.BusinessException;
import com.tre.commons.numbering.DocumentNumberAllocator;
import com.tre.commons.reference.RefLocation;
import com.tre.commons.reference.ReferenceData;
import com.tre.commons.security.CurrentUser;
import com.tre.commons.time.BusinessClock;
import com.tre.purchase.event.PurchaseEvents;
import com.tre.purchase.order.LinePricer.Priced;
import com.tre.purchase.order.OrderDtos.Approval;
import com.tre.purchase.order.OrderDtos.CancelRequest;
import com.tre.purchase.order.OrderDtos.DecisionRequest;
import com.tre.purchase.order.OrderDtos.InboxItem;
import com.tre.purchase.order.OrderDtos.LineInput;
import com.tre.purchase.order.OrderDtos.OrderDetail;
import com.tre.purchase.order.OrderDtos.OrderLine;
import com.tre.purchase.order.OrderDtos.OrderRequest;
import com.tre.purchase.order.OrderDtos.PurchaseOrder;
import com.tre.purchase.order.OrderDtos.RejectRequest;
import com.tre.purchase.remote.CatalogClient.Variant;
import com.tre.purchase.remote.OrganizationClient.ApprovalBand;
import com.tre.purchase.remote.Remote;
import com.tre.purchase.vendor.VendorDtos.Vendor;
import com.tre.purchase.vendor.VendorDtos.VendorItem;
import com.tre.purchase.vendor.VendorService;
import com.tre.tax.GapPolicy;
import com.tre.tax.PriceMode;
import com.tre.tax.SupplyType;
import com.tre.tax.TaxCalculator;
import com.tre.tax.TaxRuleSet;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Purchase orders: draft, submit for approval (band from organization-service, BR-APR-01), approve or reject by a
 * different user holding the band's role or a higher band's role (BR-APR-02), cancel and short-close.
 * Tolerances (BR-PUR-01, BR-FAB-01) are copied onto each line at submit, so later setting changes do not alter an
 * order that is already out with the vendor.
 */
@Service
public class OrderService {

    public static final String GAP_POLICY_SETTING = "tax.inclusive-slab-gap.policy";
    static final String OVER_RECEIPT_SETTING = "purchase.over-receipt.tolerance-percent";
    static final String ROLL_TOLERANCE_SETTING = "purchase.roll.tolerance-percent";
    static final String DOC_TYPE = "PURCHASE_ORDER";
    private static final Set<String> SHIP_TO_TYPES = Set.of("CENTRAL_WAREHOUSE", "MANUFACTURING_UNIT");

    private final JdbcClient jdbc;
    private final AuditWriter audit;
    private final ReferenceData reference;
    private final DocumentNumberAllocator numbers;
    private final BusinessClock clock;
    private final VendorService vendors;
    private final Remote remote;
    private final PurchaseEvents events;
    private final LinePricer pricer;
    private final ObjectMapper mapper;

    OrderService(JdbcClient jdbc, AuditWriter audit, ReferenceData reference, DocumentNumberAllocator numbers, BusinessClock clock,
            VendorService vendors, Remote remote, PurchaseEvents events, TaxCalculator calculator, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.reference = reference;
        this.numbers = numbers;
        this.clock = clock;
        this.vendors = vendors;
        this.remote = remote;
        this.events = events;
        this.pricer = new LinePricer(calculator);
        this.mapper = mapper;
    }

    // ---------------------------------------------------------------- reads

    public PageResponse<PurchaseOrder> search(Long vendorId, String status, Long shipToLocationId, LocalDate from, LocalDate to,
            int page, int size) {
        int s = Math.min(Math.max(size, 1), 200);
        int p = Math.max(page, 0);
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> params = new HashMap<>();
        if (vendorId != null) {
            where.append(" AND vendor_id = :vendor");
            params.put("vendor", vendorId);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = :status");
            params.put("status", status);
        }
        if (shipToLocationId != null) {
            where.append(" AND ship_to_location_id = :shipTo");
            params.put("shipTo", shipToLocationId);
        }
        if (from != null) {
            where.append(" AND po_date >= :from");
            params.put("from", from);
        }
        if (to != null) {
            where.append(" AND po_date <= :to");
            params.put("to", to);
        }
        java.util.Collection<Long> scope = CurrentUser.locationFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return PageResponse.of(List.of(), p, s, 0);
            }
            where.append(" AND (ordering_location_id IN (:scope) OR ship_to_location_id IN (:scope))");
            params.put("scope", scope);
        }
        long total = jdbc.sql("SELECT COUNT(*) FROM purchase_order" + where).params(params).query(Long.class).single();
        params.put("limit", s);
        params.put("offset", p * s);
        List<PurchaseOrder> rows = jdbc.sql("SELECT " + PurchaseOrder.COLUMNS + " FROM purchase_order" + where
                + " ORDER BY po_date DESC, id DESC LIMIT :limit OFFSET :offset").params(params).query(PurchaseOrder.class).list();
        return PageResponse.of(rows, p, s, total);
    }

    public PurchaseOrder order(long id) {
        PurchaseOrder po = jdbc.sql("SELECT " + PurchaseOrder.COLUMNS + " FROM purchase_order WHERE id=?").param(id)
                .query(PurchaseOrder.class).optional()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-PO", "Purchase order " + id + " was not found."));
        requireScope(po);
        return po;
    }

    public List<OrderLine> lines(long poId) {
        return jdbc.sql("SELECT " + OrderLine.COLUMNS + " FROM purchase_order_line WHERE purchase_order_id=? ORDER BY line_no")
                .param(poId).query(OrderLine.class).list();
    }

    public OrderDetail detail(long id) {
        return detail(order(id), List.of());
    }

    private OrderDetail detail(PurchaseOrder po, List<String> warnings) {
        Vendor v = vendors.vendor(po.vendorId());
        List<Approval> approvals = jdbc.sql("SELECT " + Approval.COLUMNS + " FROM approval_record WHERE document_type=? AND document_id=?"
                + " ORDER BY revision_no, step_no, id").params(DOC_TYPE, po.id()).query(Approval.class).list();
        return new OrderDetail(po, v.code(), v.legalName(), lines(po.id()), approvals, warnings);
    }

    // ---------------------------------------------------------------- draft

    @Transactional
    public OrderDetail create(OrderRequest r) {
        Vendor vendor = vendors.requireActive(r.vendorId());
        RefLocation ordering = orderingLocation(r.orderingLocationId());
        RefLocation shipTo = shipTo(vendor, r.shipToLocationId());
        LocalDate today = clock.businessDate();
        validateExpected(r.expectedDate(), today);
        Pricing pricing = price(vendor, shipTo, today, r.lines(), r.freightEstimate());
        String fy = BusinessClock.fyCode(today);
        String number = numbers.next(DOC_TYPE, ordering.locationId(), ordering.code(), fy, "P");
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO purchase_order (po_number, fy_code, vendor_id, ordering_location_id, ship_to_location_id, po_date,"
                        + " expected_date, supply_type, place_of_supply_state, prices_tax_inclusive, payment_terms_days, remarks,"
                        + " created_by, updated_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                .params(number, fy, vendor.id(), ordering.locationId(), shipTo.locationId(), today, r.expectedDate(),
                        pricing.supply().name(), shipTo.stateCode(), vendor.pricesTaxInclusive(), vendor.creditDays(),
                        trim(r.remarks()), CurrentUser.id(), CurrentUser.id())
                .update(keys, "id");
        long poId = keys.getKey().longValue();
        writeLines(poId, pricing);
        writeTotals(poId, pricing);
        audit.record("PO_CREATED", "purchase_order", poId, ordering.locationId(), null, null,
                Map.of("poNumber", number, "vendorId", vendor.id(), "grandTotal", pricing.grandTotal()));
        return detail(order(poId), pricing.warnings());
    }

    /** Replaces header fields and all lines of a draft. */
    @Transactional
    public OrderDetail update(long poId, OrderRequest r) {
        if (r.version() == null) {
            throw BusinessException.badRequest("VAL-400-VERSION", "version is required when updating a purchase order.");
        }
        PurchaseOrder po = lock(poId);
        requireStatus(po, "DRAFT");
        requireVersion(po, r.version());
        if (po.vendorId() != r.vendorId()) {
            throw BusinessException.unprocessable("PUR-422-PO-VENDOR", "The vendor of a purchase order cannot be changed. Cancel it and raise a new one.");
        }
        Vendor vendor = vendors.requireActive(r.vendorId());
        RefLocation shipTo = shipTo(vendor, r.shipToLocationId());
        LocalDate today = clock.businessDate();
        validateExpected(r.expectedDate(), today);
        Pricing pricing = price(vendor, shipTo, today, r.lines(), r.freightEstimate());
        jdbc.sql("DELETE FROM purchase_order_line WHERE purchase_order_id=?").param(poId).update();
        writeLines(poId, pricing);
        int rows = jdbc.sql("UPDATE purchase_order SET ship_to_location_id=?, po_date=?, expected_date=?, supply_type=?,"
                        + " place_of_supply_state=?, prices_tax_inclusive=?, payment_terms_days=?, remarks=?, updated_by=?, version=version+1"
                        + " WHERE id=? AND version=?")
                .params(shipTo.locationId(), today, r.expectedDate(), pricing.supply().name(), shipTo.stateCode(),
                        vendor.pricesTaxInclusive(), vendor.creditDays(), trim(r.remarks()), CurrentUser.id(), poId, r.version())
                .update();
        requireUpdated(rows, "Purchase order " + po.poNumber());
        writeTotals(poId, pricing);
        audit.record("PO_UPDATED", "purchase_order", poId, po.orderingLocationId(), null, null,
                Map.of("grandTotal", pricing.grandTotal(), "lines", pricing.lines().size()));
        return detail(order(poId), pricing.warnings());
    }

    // ---------------------------------------------------------------- approval

    /**
     * Re-prices the draft on today's date (tax rules and PO date are those of the day it goes out), copies the
     * tolerances onto the lines and opens an approval step for the matching band.
     */
    @Transactional
    public OrderDetail submit(long poId, DecisionRequest r) {
        PurchaseOrder po = lock(poId);
        requireStatus(po, "DRAFT");
        requireVersion(po, r.version());
        Vendor vendor = vendors.requireActive(po.vendorId());
        RefLocation shipTo = shipTo(vendor, po.shipToLocationId());
        LocalDate today = clock.businessDate();
        List<OrderLine> current = lines(poId);
        List<LineInput> inputs = current.stream()
                .map(l -> new LineInput(l.variantId(), l.txnUomCode(), l.txnQty(), l.unitPrice(), l.discountPercent())).toList();
        Pricing pricing = price(vendor, shipTo, today, inputs, po.freightEstimate());
        if (pricing.grandTotal().signum() <= 0) {
            throw BusinessException.unprocessable("PUR-422-PO-ZERO", "A purchase order must have a value above zero.");
        }
        jdbc.sql("DELETE FROM purchase_order_line WHERE purchase_order_id=?").param(poId).update();
        writeLines(poId, pricing);
        for (PricedLine l : pricing.lines()) {
            jdbc.sql("UPDATE purchase_order_line SET over_receipt_tolerance_pct=? WHERE purchase_order_id=? AND line_no=?")
                    .params(tolerance(l.variant(), today, shipTo.locationId()), poId, l.lineNo()).update();
        }
        writeTotals(poId, pricing);
        Remote.Approval band = remote.resolvePoApproval(pricing.grandTotal(), today);
        int rows = jdbc.sql("UPDATE purchase_order SET status='PENDING_APPROVAL', po_date=?, supply_type=?, submitted_at=UTC_TIMESTAMP(6),"
                        + " updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(today, pricing.supply().name(), CurrentUser.id(), poId, r.version()).update();
        requireUpdated(rows, "Purchase order " + po.poNumber());
        jdbc.sql("DELETE FROM approval_record WHERE document_type=? AND document_id=? AND revision_no=? AND decision='REJECTED'")
                .params(DOC_TYPE, poId, po.revisionNo()).update();
        jdbc.sql("INSERT INTO approval_record (document_type, document_id, revision_no, step_no, rule_code, required_role, amount,"
                        + " requested_by, comment) VALUES (?,?,?,?,?,?,?,?,?)")
                .params(DOC_TYPE, poId, po.revisionNo(), band.matched().stepNo(), band.matched().ruleCode(),
                        band.matched().approverRoleCode(), pricing.grandTotal(), CurrentUser.id(), trim(r.comment()))
                .update();
        audit.record("PO_SUBMITTED", "purchase_order", poId, po.orderingLocationId(), null, trim(r.comment()),
                Map.of("grandTotal", pricing.grandTotal(), "rule", band.matched().ruleCode(), "role", band.matched().approverRoleCode()));
        return detail(order(poId), pricing.warnings());
    }

    @Transactional
    public OrderDetail approve(long poId, DecisionRequest r) {
        PurchaseOrder po = lock(poId);
        requireStatus(po, "PENDING_APPROVAL");
        requireVersion(po, r.version());
        Approval pending = pendingApproval(po);
        requireApprover(po, pending);
        jdbc.sql("UPDATE approval_record SET decision='APPROVED', decided_by=?, decided_at=UTC_TIMESTAMP(6), comment=COALESCE(?, comment)"
                + " WHERE id=? AND decision='PENDING'").params(CurrentUser.id(), trim(r.comment()), pending.id()).update();
        int rows = jdbc.sql("UPDATE purchase_order SET status='APPROVED', approved_at=UTC_TIMESTAMP(6), approved_by=?, updated_by=?,"
                + " version=version+1 WHERE id=? AND version=?").params(CurrentUser.id(), CurrentUser.id(), poId, r.version()).update();
        requireUpdated(rows, "Purchase order " + po.poNumber());
        OrderDetail approved = detail(order(poId), List.of());
        jdbc.sql("INSERT INTO purchase_order_revision (purchase_order_id, revision_no, snapshot, change_reason, changed_by, approved_by,"
                        + " approved_at) VALUES (?,?,?,?,?,?,UTC_TIMESTAMP(6))")
                .params(poId, po.revisionNo(), mapper.writeValueAsString(approved), "Initial approval", pending.requestedBy(), CurrentUser.id())
                .update();
        for (OrderLine l : approved.lines()) {
            jdbc.sql("UPDATE vendor_item SET last_unit_price=?, updated_by=? WHERE vendor_id=? AND variant_id=?")
                    .params(l.unitPrice(), CurrentUser.id(), po.vendorId(), l.variantId()).update();
        }
        audit.record("PO_APPROVED", "purchase_order", poId, po.orderingLocationId(), null, trim(r.comment()),
                Map.of("grandTotal", po.grandTotal(), "rule", pending.ruleCode()));
        events.orderChanged(approved);
        return approved;
    }

    @Transactional
    public OrderDetail reject(long poId, RejectRequest r) {
        PurchaseOrder po = lock(poId);
        requireStatus(po, "PENDING_APPROVAL");
        requireVersion(po, r.version());
        Approval pending = pendingApproval(po);
        requireApprover(po, pending);
        jdbc.sql("UPDATE approval_record SET decision='REJECTED', decided_by=?, decided_at=UTC_TIMESTAMP(6), comment=? WHERE id=?")
                .params(CurrentUser.id(), r.comment().strip(), pending.id()).update();
        int rows = jdbc.sql("UPDATE purchase_order SET status='DRAFT', submitted_at=NULL, updated_by=?, version=version+1 WHERE id=? AND version=?")
                .params(CurrentUser.id(), poId, r.version()).update();
        requireUpdated(rows, "Purchase order " + po.poNumber());
        audit.record("PO_REJECTED", "purchase_order", poId, po.orderingLocationId(), null, r.comment().strip(), null);
        return detail(order(poId), List.of());
    }

    /** Pending approvals the caller may act on, plus the ones they raised. */
    public List<InboxItem> inbox() {
        List<Map<String, Object>> rows = jdbc.sql("SELECT a.id, a.document_id, po.po_number, v.legal_name, a.amount, a.rule_code,"
                        + " a.required_role, a.requested_by, a.requested_at, po.created_by, po.ordering_location_id FROM approval_record a"
                        + " JOIN purchase_order po ON po.id = a.document_id AND a.document_type = 'PURCHASE_ORDER'"
                        + " JOIN vendor v ON v.id = po.vendor_id WHERE a.decision = 'PENDING' AND po.status = 'PENDING_APPROVAL'"
                        + " AND a.revision_no = po.revision_no ORDER BY a.requested_at")
                .query().listOfRows();
        if (rows.isEmpty()) {
            return List.of();
        }
        List<ApprovalBand> bands = remote.resolvePoApproval(BigDecimal.ONE, clock.businessDate()).bands();
        Set<String> myRoles = new HashSet<>(CurrentUser.roles());
        boolean mayApprove = CurrentUser.has("PURCHASE_PO_APPROVE");
        String me = CurrentUser.id();
        List<InboxItem> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            long orderingLocation = ((Number) row.get("ordering_location_id")).longValue();
            if (!CurrentUser.canAccessLocation(orderingLocation)) {
                continue;
            }
            String requiredRole = (String) row.get("required_role");
            String requestedBy = (String) row.get("requested_by");
            boolean can = mayApprove && !me.equals(requestedBy) && !me.equals(row.get("created_by"))
                    && qualifies(myRoles, requiredRole, (String) row.get("rule_code"), bands);
            if (can || me.equals(requestedBy)) {
                out.add(new InboxItem(((Number) row.get("id")).longValue(), ((Number) row.get("document_id")).longValue(),
                        (String) row.get("po_number"), (String) row.get("legal_name"), (BigDecimal) row.get("amount"),
                        (String) row.get("rule_code"), requiredRole, requestedBy, (java.time.LocalDateTime) row.get("requested_at"), can));
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- cancel / close

    @Transactional
    public OrderDetail cancel(long poId, CancelRequest r) {
        PurchaseOrder po = lock(poId);
        requireVersion(po, r.version());
        if (!Set.of("DRAFT", "PENDING_APPROVAL", "APPROVED").contains(po.status())) {
            throw BusinessException.conflict("PUR-409-PO-STATUS",
                    "A " + po.status() + " purchase order cannot be cancelled. Short-close it instead if goods were received.");
        }
        if (!"DRAFT".equals(po.status()) && !CurrentUser.has("PURCHASE_PO_CANCEL")) {
            throw BusinessException.forbidden("PUR-403-PO-CANCEL", "Only a user allowed to cancel purchase orders can cancel a submitted order.");
        }
        boolean anyReceived = lines(poId).stream().anyMatch(l -> l.receivedStockQty().signum() > 0);
        if (anyReceived) {
            throw BusinessException.conflict("PUR-409-PO-RECEIVED", "Goods were already received against this order; short-close it instead.");
        }
        jdbc.sql("UPDATE purchase_order_line SET status='CANCELLED', updated_by=?, version=version+1 WHERE purchase_order_id=?")
                .params(CurrentUser.id(), poId).update();
        int rows = jdbc.sql("UPDATE purchase_order SET status='CANCELLED', cancelled_at=UTC_TIMESTAMP(6), cancel_reason_code=?,"
                + " updated_by=?, version=version+1 WHERE id=? AND version=?").params(r.reasonCode(), CurrentUser.id(), poId, r.version()).update();
        requireUpdated(rows, "Purchase order " + po.poNumber());
        audit.record("PO_CANCELLED", "purchase_order", poId, po.orderingLocationId(), r.reasonCode(), trim(r.comment()),
                Map.of("from", po.status()));
        OrderDetail d = detail(order(poId), List.of());
        if ("APPROVED".equals(po.status())) {
            events.orderChanged(d);
        }
        return d;
    }

    /** Closes the open balance of every line; received quantities stay as they are (BR-PUR-03). */
    @Transactional
    public OrderDetail shortClose(long poId, CancelRequest r) {
        PurchaseOrder po = lock(poId);
        requireVersion(po, r.version());
        requireStatus(po, "APPROVED", "PARTIALLY_RECEIVED");
        for (OrderLine l : lines(poId)) {
            if (l.openQty().signum() > 0 && !"CANCELLED".equals(l.status())) {
                jdbc.sql("UPDATE purchase_order_line SET short_closed_stock_qty=?, status='SHORT_CLOSED', updated_by=?, version=version+1"
                        + " WHERE id=?").params(l.openQty(), CurrentUser.id(), l.id()).update();
            }
        }
        int rows = jdbc.sql("UPDATE purchase_order SET status='SHORT_CLOSED', closed_at=UTC_TIMESTAMP(6), cancel_reason_code=?,"
                + " updated_by=?, version=version+1 WHERE id=? AND version=?").params(r.reasonCode(), CurrentUser.id(), poId, r.version()).update();
        requireUpdated(rows, "Purchase order " + po.poNumber());
        audit.record("PO_SHORT_CLOSED", "purchase_order", poId, po.orderingLocationId(), r.reasonCode(), trim(r.comment()), null);
        OrderDetail d = detail(order(poId), List.of());
        events.orderChanged(d);
        return d;
    }

    // ---------------------------------------------------------------- receipt hooks (called inside the GRN transaction)

    /** Locks the order for a receipt; it must be approved and not yet complete. */
    public PurchaseOrder lockForReceipt(long poId) {
        PurchaseOrder po = lock(poId);
        requireStatus(po, "APPROVED", "PARTIALLY_RECEIVED");
        return po;
    }

    /** Adds received quantities and moves line and order status forward. */
    public void applyReceipt(PurchaseOrder po, Map<Long, BigDecimal> receivedByLine) {
        for (Map.Entry<Long, BigDecimal> e : receivedByLine.entrySet()) {
            jdbc.sql("UPDATE purchase_order_line SET received_stock_qty = received_stock_qty + ?, status = CASE WHEN"
                            + " received_stock_qty >= stock_qty THEN 'RECEIVED' ELSE 'PARTIALLY_RECEIVED' END, updated_by=?, version=version+1"
                            + " WHERE id=? AND purchase_order_id=?")
                    .params(e.getValue(), CurrentUser.id(), e.getKey(), po.id()).update();
        }
        long open = jdbc.sql("SELECT COUNT(*) FROM purchase_order_line WHERE purchase_order_id=? AND status IN ('OPEN','PARTIALLY_RECEIVED')")
                .param(po.id()).query(Long.class).single();
        String status = open == 0 ? "RECEIVED" : "PARTIALLY_RECEIVED";
        jdbc.sql("UPDATE purchase_order SET status=?, closed_at = CASE WHEN ?='RECEIVED' THEN UTC_TIMESTAMP(6) ELSE closed_at END,"
                + " updated_by=?, version=version+1 WHERE id=?").params(status, status, CurrentUser.id(), po.id()).update();
        events.orderChanged(detail(order(po.id()), List.of()));
    }

    // ---------------------------------------------------------------- pricing

    record PricedLine(int lineNo, Variant variant, String vendorItemCode, String txnUom, BigDecimal txnQty, BigDecimal factor,
            BigDecimal stockQty, BigDecimal unitPrice, BigDecimal discountPercent, Priced priced) {
    }

    record Pricing(SupplyType supply, List<PricedLine> lines, BigDecimal freight, List<String> warnings) {

        BigDecimal sum(java.util.function.Function<Priced, BigDecimal> f) {
            return lines.stream().map(l -> f.apply(l.priced())).reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        BigDecimal grandTotal() {
            return sum(Priced::lineTotal).add(freight);
        }
    }

    private Pricing price(Vendor vendor, RefLocation shipTo, LocalDate on, List<LineInput> inputs, BigDecimal freight) {
        Map<Long, Variant> variants = remote.variants(inputs.stream().map(LineInput::variantId).toList());
        Set<Long> seen = new HashSet<>();
        for (LineInput in : inputs) {
            if (!seen.add(in.variantId())) {
                throw BusinessException.unprocessable("PUR-422-PO-DUPLICATE-ITEM",
                        "Item " + variants.get(in.variantId()).skuCode() + " is on the order twice; combine the quantities into one line.");
            }
        }
        SupplyType supply = SupplyType.of(vendor.stateCode(), shipTo.stateCode());
        PriceMode mode = vendor.pricesTaxInclusive() ? PriceMode.INCLUSIVE : PriceMode.EXCLUSIVE;
        GapPolicy gap = vendor.chargesGst() ? gapPolicy(on, shipTo.locationId()) : null;
        Map<String, TaxRuleSet> ruleCache = new HashMap<>();
        Map<String, BigDecimal> factorCache = new HashMap<>();
        List<PricedLine> out = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int lineNo = 0;
        for (LineInput in : inputs) {
            lineNo++;
            Variant v = variants.get(in.variantId());
            if (!v.active()) {
                throw BusinessException.unprocessable("PUR-422-VARIANT-INACTIVE", "Item " + v.skuCode() + " is not active and cannot be ordered.");
            }
            java.util.Optional<VendorItem> vi = vendors.item(vendor.id(), v.variantId());
            String txnUom = trim(in.txnUomCode()) != null ? in.txnUomCode().strip()
                    : vi.filter(VendorItem::active).map(VendorItem::purchaseUomCode).orElse(v.stockUom());
            if (v.rollTracked() && !txnUom.equals(v.stockUom())) {
                throw BusinessException.unprocessable("PUR-422-ROLL-UOM",
                        "Roll fabric " + v.skuCode() + " is ordered in " + v.stockUom() + " so that each roll's length can be checked.");
            }
            BigDecimal factor = factorCache.computeIfAbsent(v.productId() + "|" + txnUom,
                    k -> remote.purchaseConversion(v.productId(), txnUom, v.stockUom()));
            BigDecimal stockQty = in.txnQty().multiply(factor).setScale(3, RoundingMode.HALF_UP);
            if (stockQty.signum() <= 0) {
                throw BusinessException.unprocessable("PUR-422-PO-QTY", "Line " + lineNo + ": quantity is too small.");
            }
            if (v.uomDecimals() == 0 && stockQty.stripTrailingZeros().scale() > 0) {
                throw BusinessException.unprocessable("PUR-422-PO-QTY-WHOLE",
                        "Line " + lineNo + ": " + v.skuCode() + " is counted in whole " + v.stockUom() + ".");
            }
            TaxRuleSet rules = vendor.chargesGst() ? ruleCache.computeIfAbsent(v.hsnCode(), h -> remote.taxRules(h, on)) : null;
            Priced priced = pricer.price(new LinePricer.Input(String.valueOf(lineNo), in.txnQty(), stockQty, in.unitPrice(),
                    in.discountPercent(), vendor.chargesGst(), mode, supply, gap, rules));
            if (priced.warning() != null) {
                warnings.add("Line " + lineNo + " (" + v.skuCode() + "): " + priced.warning());
            }
            out.add(new PricedLine(lineNo, v, vi.map(VendorItem::vendorItemCode).orElse(null), txnUom, in.txnQty(), factor, stockQty,
                    in.unitPrice(), in.discountPercent() == null ? BigDecimal.ZERO : in.discountPercent(), priced));
        }
        return new Pricing(supply, out, freight == null ? BigDecimal.ZERO.setScale(2) : freight.setScale(2, RoundingMode.HALF_UP), warnings);
    }

    /** BR-TAX-09: read from the organization setting copy, never assumed in code (provisional until the CA confirms). */
    private GapPolicy gapPolicy(LocalDate on, long locationId) {
        String value = reference.stringSetting(GAP_POLICY_SETTING, on, locationId);
        try {
            return GapPolicy.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw BusinessException.unprocessable("PUR-422-GAP-POLICY", "Setting " + GAP_POLICY_SETTING + " has unknown value " + value + ".");
        }
    }

    private BigDecimal tolerance(Variant v, LocalDate on, long locationId) {
        String key = v.rollTracked() ? ROLL_TOLERANCE_SETTING : OVER_RECEIPT_SETTING;
        JsonNode node = reference.setting(key, on, locationId, v.categoryCode(), null)
                .orElseThrow(() -> BusinessException.unprocessable("REF-422-SETTING",
                        "Setting " + key + " is not available here. Ask an admin to republish organization settings."));
        BigDecimal pct = node.isNumber() ? node.decimalValue() : new BigDecimal(node.asString());
        return pct.setScale(2, RoundingMode.HALF_UP);
    }

    private void writeLines(long poId, Pricing pricing) {
        for (PricedLine l : pricing.lines()) {
            Priced p = l.priced();
            jdbc.sql("INSERT INTO purchase_order_line (purchase_order_id, line_no, variant_id, vendor_item_code, hsn_code, txn_uom_code,"
                            + " txn_qty, conversion_factor, stock_uom_code, stock_qty, unit_price, discount_percent, discount_amount,"
                            + " taxable_value, gst_rate, cgst_amount, sgst_amount, igst_amount, cess_amount, line_total, created_by, updated_by)"
                            + " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
                    .params(poId, l.lineNo(), l.variant().variantId(), l.vendorItemCode(), l.variant().hsnCode(), l.txnUom(), l.txnQty(),
                            l.factor(), l.variant().stockUom(), l.stockQty(), l.unitPrice(), l.discountPercent(), p.discount(), p.taxable(),
                            p.gstRate(), p.cgst(), p.sgst(), p.igst(), p.cess(), p.lineTotal(), CurrentUser.id(), CurrentUser.id())
                    .update();
        }
    }

    private void writeTotals(long poId, Pricing p) {
        jdbc.sql("UPDATE purchase_order SET gross_total=?, discount_total=?, taxable_total=?, cgst_total=?, sgst_total=?, igst_total=?,"
                        + " cess_total=?, freight_estimate=?, grand_total=? WHERE id=?")
                .params(p.sum(Priced::gross), p.sum(Priced::discount), p.sum(Priced::taxable), p.sum(Priced::cgst), p.sum(Priced::sgst),
                        p.sum(Priced::igst), p.sum(Priced::cess), p.freight(), p.grandTotal(), poId)
                .update();
    }

    // ---------------------------------------------------------------- guards

    private PurchaseOrder lock(long poId) {
        PurchaseOrder po = jdbc.sql("SELECT " + PurchaseOrder.COLUMNS + " FROM purchase_order WHERE id=? FOR UPDATE").param(poId)
                .query(PurchaseOrder.class).optional()
                .orElseThrow(() -> BusinessException.notFound("PUR-404-PO", "Purchase order " + poId + " was not found."));
        requireScope(po);
        return po;
    }

    private static void requireScope(PurchaseOrder po) {
        if (!CurrentUser.canAccessLocation(po.orderingLocationId()) && !CurrentUser.canAccessLocation(po.shipToLocationId())) {
            throw BusinessException.notFound("PUR-404-PO", "Purchase order " + po.id() + " was not found.");
        }
    }

    private static void requireStatus(PurchaseOrder po, String... allowed) {
        for (String s : allowed) {
            if (s.equals(po.status())) {
                return;
            }
        }
        throw BusinessException.conflict("PUR-409-PO-STATUS",
                "Purchase order " + po.poNumber() + " is " + po.status() + "; this action needs " + String.join(" or ", allowed) + ".");
    }

    private static void requireVersion(PurchaseOrder po, Integer version) {
        if (version == null || po.version() != version) {
            throw com.tre.purchase.PurchaseErrors.stale("Purchase order " + po.poNumber());
        }
    }

    private Approval pendingApproval(PurchaseOrder po) {
        return jdbc.sql("SELECT " + Approval.COLUMNS + " FROM approval_record WHERE document_type=? AND document_id=? AND revision_no=?"
                        + " AND decision='PENDING' ORDER BY step_no LIMIT 1").params(DOC_TYPE, po.id(), po.revisionNo())
                .query(Approval.class).optional()
                .orElseThrow(() -> BusinessException.conflict("PUR-409-NO-PENDING-APPROVAL", "This order has no pending approval step."));
    }

    /** BR-APR-02: never the creator or the requester; must hold the band's role or a higher band's role. */
    private void requireApprover(PurchaseOrder po, Approval pending) {
        CurrentUser.requireDifferentFrom(po.createdBy(), "PUR-403-SELF-APPROVAL", "You created this purchase order, so someone else must approve it.");
        CurrentUser.requireDifferentFrom(pending.requestedBy(), "PUR-403-SELF-APPROVAL", "You submitted this purchase order, so someone else must approve it.");
        CurrentUser.requireLocation(po.orderingLocationId());
        List<ApprovalBand> bands = remote.resolvePoApproval(pending.amount(), pending.requestedAt().toLocalDate()).bands();
        if (!qualifies(new HashSet<>(CurrentUser.roles()), pending.requiredRole(), pending.ruleCode(), bands)) {
            throw BusinessException.forbidden("PUR-403-APPROVAL-BAND", "This order (" + pending.amount().toPlainString() + ", band "
                    + pending.ruleCode() + ") needs approval by " + pending.requiredRole() + " or a higher band.");
        }
    }

    static boolean qualifies(Set<String> roles, String requiredRole, String ruleCode, List<ApprovalBand> bands) {
        if (roles.contains(requiredRole)) {
            return true;
        }
        ApprovalBand band = bands.stream().filter(b -> b.ruleCode().equals(ruleCode)).findFirst().orElse(null);
        if (band == null) {
            return false;
        }
        return bands.stream().anyMatch(b -> b.stepNo() == band.stepNo() && b.minAmount().compareTo(band.minAmount()) > 0
                && roles.contains(b.approverRoleCode()));
    }

    private RefLocation orderingLocation(Long id) {
        RefLocation loc = id == null
                ? reference.locationByType("HEAD_OFFICE").orElseThrow(() -> BusinessException.unprocessable("PUR-422-NO-HO",
                        "No head office is known here. Ask an admin to republish organization data."))
                : reference.requireActiveLocation(id);
        CurrentUser.requireLocation(loc.locationId());
        return loc;
    }

    /** BR-PUR-05: CW or CMU, or a branch the vendor is approved to deliver to directly. */
    private RefLocation shipTo(Vendor vendor, long locationId) {
        RefLocation loc = reference.requireActiveLocation(locationId);
        if (!loc.stockHolding()) {
            throw BusinessException.unprocessable("PUR-422-SHIP-TO", loc.code() + " does not hold stock.");
        }
        if (!SHIP_TO_TYPES.contains(loc.locationType())) {
            boolean direct = "BRANCH".equals(loc.locationType()) && vendor.directDeliveryAllowed()
                    && vendors.directDeliveryLocations(vendor.id()).contains(locationId);
            if (!direct) {
                throw BusinessException.unprocessable("PUR-422-SHIP-TO",
                        "Goods are delivered to the warehouse or manufacturing unit. " + loc.code()
                                + " may receive directly only if the vendor is approved for direct delivery to it (BR-PUR-05).");
            }
        }
        if (loc.stateCode() == null) {
            throw BusinessException.unprocessable("PUR-422-LOCATION-STATE", "Location " + loc.code() + " has no GST state.");
        }
        return loc;
    }

    private static void validateExpected(LocalDate expected, LocalDate today) {
        if (expected != null && expected.isBefore(today)) {
            throw BusinessException.unprocessable("PUR-422-EXPECTED-DATE", "The expected delivery date cannot be in the past.");
        }
    }
}
