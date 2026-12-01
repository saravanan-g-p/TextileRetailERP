package com.tre.tax;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Stateless GST calculator.
 *
 * <p>Rules applied (see docs/decisions/business-rules-and-assumptions.md):
 * <ul>
 *   <li>BR-TAX-03: rates and slabs come only from the supplied {@link TaxRuleSet}.</li>
 *   <li>BR-TAX-04: the slab is chosen on post-discount taxable value per stock unit.</li>
 *   <li>BR-TAX-05/06: inclusive amounts are back-calculated; exclusive amounts are the taxable value.</li>
 *   <li>BR-TAX-02: intra-state splits into CGST/SGST; the paisa difference goes to CGST so the line adds up.</li>
 *   <li>BR-TAX-09 (provisional): slab gap handled by {@link GapPolicy} from settings.</li>
 * </ul>
 */
public final class TaxCalculator {

    private static final BigDecimal TWO = BigDecimal.valueOf(2);

    public List<TaxLineResult> calculate(List<TaxLineRequest> lines, TaxPolicy policy) {
        return lines.stream().map(line -> calculate(line, policy)).toList();
    }

    public TaxLineResult calculate(TaxLineRequest line, TaxPolicy policy) {
        SlabChoice choice = chooseSlab(line, policy);
        TaxSlab slab = choice.slab();
        BigDecimal amount = Money.round(line.amount());

        BigDecimal taxable;
        BigDecimal gstAmount;
        BigDecimal cessAmount;
        if (policy.priceMode() == PriceMode.INCLUSIVE) {
            taxable = taxableFromInclusive(amount, slab.combinedRate());
            BigDecimal totalTax = amount.subtract(taxable);
            cessAmount = slab.cessRate().signum() == 0 ? zero() : Money.percentOf(taxable, slab.cessRate());
            if (cessAmount.compareTo(totalTax) > 0) {
                cessAmount = totalTax;
            }
            gstAmount = totalTax.subtract(cessAmount);
        } else {
            taxable = amount;
            cessAmount = slab.cessRate().signum() == 0 ? zero() : Money.percentOf(taxable, slab.cessRate());
            gstAmount = policy.supplyType() == SupplyType.INTRA_STATE
                    ? Money.percentOf(taxable, slab.gstRate().divide(TWO)).multiply(TWO)
                    : Money.percentOf(taxable, slab.gstRate());
        }

        BigDecimal cgst = zero();
        BigDecimal sgst = zero();
        BigDecimal igst = zero();
        BigDecimal halfRate = slab.gstRate().divide(TWO); // dividing by 2 always terminates
        if (policy.supplyType() == SupplyType.INTRA_STATE) {
            cgst = Money.round(gstAmount.divide(TWO, Money.WORK_SCALE, RoundingMode.HALF_UP));
            sgst = gstAmount.subtract(cgst);
        } else {
            igst = gstAmount;
        }
        BigDecimal lineTotal = taxable.add(cgst).add(sgst).add(igst).add(cessAmount);
        boolean intra = policy.supplyType() == SupplyType.INTRA_STATE;
        return new TaxLineResult(
                line.lineRef(),
                line.rules().hsnCode(),
                taxable,
                slab.gstRate(),
                intra ? halfRate : zero(),
                intra ? halfRate : zero(),
                intra ? zero() : slab.gstRate(),
                slab.cessRate(),
                cgst, sgst, igst, cessAmount,
                lineTotal,
                choice.gap(),
                choice.warning());
    }

    /**
     * Returns true when an inclusive per-unit price falls into a slab gap, so pricing
     * screens can warn before the price is saved (BR-TAX-09).
     */
    public boolean isInSlabGap(BigDecimal inclusiveUnitPrice, TaxRuleSet rules) {
        if (rules.valueBasis() == ValueBasis.NONE) {
            return false;
        }
        return findInclusiveSlab(inclusiveUnitPrice, BigDecimal.ONE, rules) == null;
    }

    private SlabChoice chooseSlab(TaxLineRequest line, TaxPolicy policy) {
        TaxRuleSet rules = line.rules();
        if (rules.valueBasis() == ValueBasis.NONE) {
            return new SlabChoice(rules.slabs().getFirst(), false, null);
        }
        if (policy.priceMode() == PriceMode.EXCLUSIVE) {
            BigDecimal perUnit = line.amount().divide(line.quantity(), Money.WORK_SCALE, RoundingMode.HALF_UP);
            for (TaxSlab slab : rules.slabs()) {
                if (slab.contains(perUnit)) {
                    return new SlabChoice(slab, false, null);
                }
            }
            // Exclusive values between two slab bounds (e.g. 2500.004) round into the nearest bound's slab.
            return new SlabChoice(nearestSlabFor(perUnit, rules), false, null);
        }
        TaxSlab match = findInclusiveSlab(line.amount(), line.quantity(), rules);
        if (match != null) {
            return new SlabChoice(match, false, null);
        }
        return resolveGap(line, policy.gapPolicy());
    }

    /** First slab whose own rate puts the back-calculated per-unit taxable value inside it; null if none (gap). */
    private TaxSlab findInclusiveSlab(BigDecimal amount, BigDecimal quantity, TaxRuleSet rules) {
        TaxSlab found = null;
        for (TaxSlab slab : rules.slabs()) {
            BigDecimal taxable = taxableFromInclusive(Money.round(amount), slab.combinedRate());
            BigDecimal perUnit = taxable.divide(quantity, Money.WORK_SCALE, RoundingMode.HALF_UP);
            if (slab.contains(perUnit)) {
                // If two slabs could both apply (only possible when a higher slab has a lower rate),
                // keep the one with the higher rate so tax is never under-collected.
                if (found == null || slab.gstRate().compareTo(found.gstRate()) > 0) {
                    found = slab;
                }
            }
        }
        return found;
    }

    private SlabChoice resolveGap(TaxLineRequest line, GapPolicy gapPolicy) {
        List<TaxSlab> slabs = line.rules().slabs();
        BigDecimal perUnitInclusive = line.amount().divide(line.quantity(), Money.WORK_SCALE, RoundingMode.HALF_UP);
        // The gap lies between slab i (taxable too high at its own rate) and slab i+1 (too low at its rate).
        TaxSlab lower = null;
        TaxSlab upper = null;
        for (int i = 0; i < slabs.size() - 1; i++) {
            TaxSlab a = slabs.get(i);
            TaxSlab b = slabs.get(i + 1);
            BigDecimal taxAtA = taxableFromInclusive(perUnitInclusive, a.combinedRate());
            BigDecimal taxAtB = taxableFromInclusive(perUnitInclusive, b.combinedRate());
            if (taxAtA.compareTo(a.maxValue()) > 0 && taxAtB.compareTo(b.minValue()) < 0) {
                lower = a;
                upper = b;
                break;
            }
        }
        if (lower == null) {
            throw new TaxCalculationException(TaxCalculationException.NO_SLAB, line.lineRef(),
                    "No tax slab of HSN " + line.rules().hsnCode() + " fits line " + line.lineRef());
        }
        TaxSlab higherRate = lower.gstRate().compareTo(upper.gstRate()) >= 0 ? lower : upper;
        TaxSlab lowerRate = higherRate == lower ? upper : lower;
        String range = "unit price " + Money.round(perUnitInclusive) + " (HSN " + line.rules().hsnCode() + ")";
        return switch (gapPolicy) {
            case HIGHER_RATE -> new SlabChoice(higherRate, true,
                    "Price is in a GST slab gap: " + range + " fits no slab; the higher rate "
                            + higherRate.gstRate() + "% was applied (BR-TAX-09, provisional)");
            case LOWER_RATE -> new SlabChoice(lowerRate, true,
                    "Price is in a GST slab gap: " + range + " fits no slab; the lower rate "
                            + lowerRate.gstRate() + "% was applied (BR-TAX-09, provisional)");
            case REJECT -> throw new TaxCalculationException(TaxCalculationException.SLAB_GAP, line.lineRef(),
                    "Price is in a GST slab gap: " + range + " fits no slab. Change the price (BR-TAX-09)");
        };
    }

    private static TaxSlab nearestSlabFor(BigDecimal perUnit, TaxRuleSet rules) {
        TaxSlab candidate = rules.slabs().getFirst();
        for (TaxSlab slab : rules.slabs()) {
            if (perUnit.compareTo(slab.minValue()) >= 0) {
                candidate = slab;
            }
        }
        return candidate;
    }

    private static BigDecimal taxableFromInclusive(BigDecimal inclusive, BigDecimal ratePercent) {
        return Money.round(inclusive.multiply(Money.HUNDRED)
                .divide(Money.HUNDRED.add(ratePercent), Money.WORK_SCALE, RoundingMode.HALF_UP));
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(Money.SCALE);
    }

    private record SlabChoice(TaxSlab slab, boolean gap, String warning) {
    }
}
