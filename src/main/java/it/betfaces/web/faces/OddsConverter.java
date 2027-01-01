package it.betfaces.web.faces;

import java.math.BigDecimal;

import jakarta.faces.component.UIComponent;
import jakarta.faces.context.FacesContext;
import jakarta.faces.convert.Converter;
import jakarta.faces.convert.ConverterException;
import jakarta.faces.convert.FacesConverter;

import it.betfaces.web.Texts;

/** Odds, kept in hundredths, shown with two decimals. */
@FacesConverter("betfaces.odds")
public class OddsConverter implements Converter<Integer> {

    @Override
    public String getAsString(FacesContext context, UIComponent component, Integer hundredths) {
        return hundredths == null ? "" : Texts.price(hundredths);
    }

    @Override
    public Integer getAsObject(FacesContext context, UIComponent component, String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(value).movePointRight(2).intValueExact();
        }
        catch (NumberFormatException | ArithmeticException e) {
            throw new ConverterException(e);
        }
    }
}
