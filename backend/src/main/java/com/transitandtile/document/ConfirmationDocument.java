package com.transitandtile.document;

import com.transitandtile.dto.response.BookingResponse;
import com.transitandtile.pricing.PriceEngine;
import java.awt.*;
import java.awt.font.*;
import java.awt.image.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.DeflaterOutputStream;
import org.springframework.stereotype.Component;

/** Private, portable confirmation. No remote images, fonts, rendering services or payment data. */
@Component
public class ConfirmationDocument {
    private static final int WIDTH=1040,HEIGHT=1471;
    private static final float LEFT=75,RIGHT=WIDTH-LEFT,CONTENT_BOTTOM=HEIGHT-105;
    private static final Font TEXT=new Font(Font.SANS_SERIF,Font.PLAIN,24);
    private static final Font HEAD=new Font(Font.SANS_SERIF,Font.BOLD,28);
    private static final Font HERO=new Font(Font.SANS_SERIF,Font.BOLD,43);
    private static final Color INK=new Color(33,47,52);
    private static final Color ACCENT=new Color(39,91,96);
    private static final java.util.concurrent.Semaphore RENDER_SLOTS=new java.util.concurrent.Semaphore(3,true);
    private static final int MAX_PAGES=48;
    private record Glyph(float top,String text) {}
    private record Sheet(byte[] image,List<Glyph> text) {}
    private record Segment(String text,Font font,int after) {}

    public byte[] render(BookingResponse stay) {
        var parts=new ArrayList<Segment>();
        heading(parts,"Stay details");
        line(parts,"Booking reference: "+stay.getBookingReference());
        line(parts,"Current status: "+stay.getStatus().replace('_',' ').toLowerCase(Locale.ROOT));
        line(parts,"Guest: "+stay.getCustomerName());
        line(parts,"Property: "+stay.getHotelName()+" / "+stay.getHotelLocation());
        line(parts,"Room category: "+stay.getRoomName());
        line(parts,"Arrival: "+stay.getCheckIn()+optional(stay.getAgreedCheckInTime()));
        line(parts,"Departure: "+stay.getCheckOut()+optional(stay.getAgreedCheckOutTime()));
        if(stay.getPropertyTimeZone()!=null)line(parts,"Property time zone: "+stay.getPropertyTimeZone());
        line(parts,"Booked nights: "+stay.getNights()+(stay.getPartySize()==null?"":" / guests: "+stay.getPartySize()));
        heading(parts,"Cancellation terms");
        if(stay.getCancellationPolicy()!=null)line(parts,stay.getCancellationPolicy());
        if(stay.getCancellationDeadline()!=null)line(parts,"Saved cutoff: "+stay.getCancellationDeadline());
        if(stay.isLegacyTermsReconstructed())line(parts,"Some older stay terms were reconstructed from the saved property record.");
        heading(parts,"Booked price (INR)");
        line(parts,"Booked total: INR "+stay.getTotalAmount().toPlainString());
        var price=stay.getPriceBreakdown();
        if(price==null||price.legacy())line(parts,"Earlier booking: the saved total is available, but not a detailed price breakdown.");
        else for(var l:price.lines()) if(l.kind()!=PriceEngine.Kind.LEGACY_TOTAL){
            String detail=l.night()==null?"":l.night()+" / ";
            line(parts,detail+l.label()+" / INR "+l.amount().toPlainString());
        }
        heading(parts,"About this document");
        line(parts,"This is a booking record, not a payment receipt, invoice, or permission to enter the property.");
        line(parts,"For the latest status or to manage the reservation, open your private booking in Transit & Tile.");
        return render("Stay confirmation",parts);
    }

    public byte[] renderSandboxInvoice(com.transitandtile.payment.CheckoutService.Invoice invoice){
        var parts=new ArrayList<Segment>();
        heading(parts,"SIMULATED ONLY / NOT A TAX INVOICE");
        line(parts,"No money moved. Do not use this document for accounting, reimbursement, or tax reporting.");
        line(parts,"Record: "+invoice.fixtureNumber());
        line(parts,"Issued: "+invoice.issuedAt());
        line(parts,"Stay: "+invoice.reference()+" / "+invoice.hotel()+" / "+invoice.room());
        line(parts,"Guest: "+invoice.traveller());
        line(parts,"Dates: "+invoice.checkIn()+" to "+invoice.checkOut());
        heading(parts,"Frozen sandbox breakdown (INR)");
        invoice.lines().forEach(x->line(parts,x));
        line(parts,"Simulated capture: INR "+invoice.amount().toPlainString());
        line(parts,"Check Manage booking for current test refund status. This frozen record does not change.");
        return render("Sandbox invoice",parts);
    }

    private static byte[] render(String title,List<Segment> parts){
        if(!RENDER_SLOTS.tryAcquire())throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,"Document generation is busy. Retry or use the accessible booking details.");
        try{return pdf(raster(title,parts));}
        catch(IOException invalid){throw new IllegalStateException("Could not prepare the confirmation document.",invalid);}
        finally {RENDER_SLOTS.release();}
    }

    private static void heading(List<Segment> lines,String text){lines.add(new Segment(text,HEAD,12));}
    private static void line(List<Segment> lines,String text){lines.add(new Segment(text,TEXT,7));}
    private static String optional(String value){return value==null?"":" at "+value;}

    private static final class PageCanvas {
        private final BufferedImage page=new BufferedImage(WIDTH,HEIGHT,BufferedImage.TYPE_INT_RGB);
        private final Graphics2D glyphs=page.createGraphics();
        private final List<Glyph> text=new ArrayList<>();
        private float y=184;

        PageCanvas(String document,int number){
            glyphs.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            glyphs.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            glyphs.setColor(new Color(251,249,245));
            glyphs.fillRect(0,0,WIDTH,HEIGHT);
            glyphs.setColor(ACCENT);glyphs.fillRect(0,0,WIDTH,14);
            glyphs.setFont(TEXT);glyphs.drawString("TRANSIT & TILE",LEFT,70);
            glyphs.setFont(HERO);glyphs.setColor(INK);
            String title=number==1?document:document+" (continued)";
            glyphs.drawString(title,LEFT,130);
            text.add(new Glyph(130,title));
            glyphs.setColor(ACCENT);glyphs.drawLine((int)LEFT,150,(int)RIGHT,150);
            glyphs.drawLine((int)LEFT,HEIGHT-85,(int)RIGHT,HEIGHT-85);
            glyphs.setFont(TEXT);glyphs.drawString("Private booking record   |   Page "+number,LEFT,HEIGHT-47);
        }

        Sheet finished()throws IOException{
            glyphs.dispose();
            int[] rgb=((DataBufferInt)page.getRaster().getDataBuffer()).getData();
            byte[] bytes=new byte[WIDTH*3];
            ByteArrayOutputStream packed=new ByteArrayOutputStream();
            try(var output=new DeflaterOutputStream(packed)){
                for(int y=0;y<HEIGHT;y++){
                    int offset=y*WIDTH;
                    for(int x=0;x<WIDTH;x++){
                        int color=rgb[offset+x],i=x*3;
                        bytes[i]=(byte)(color>>16);bytes[i+1]=(byte)(color>>8);bytes[i+2]=(byte)color;
                    }
                    output.write(bytes);
                }
            }
            page.flush();
            return new Sheet(packed.toByteArray(),List.copyOf(text));
        }
    }

    private static List<Sheet> raster(String title,List<Segment> input)throws IOException{
        var pages=new ArrayList<Sheet>();var page=new PageCanvas(title,1);
        for(var line:input){
            String text=line.text().replaceAll("[\\p{Cc}]+"," ").strip();
            if(text.isEmpty())continue;
            if(line.font().equals(HEAD)&&page.y+85>CONTENT_BOTTOM){pages.add(page.finished());page=new PageCanvas(title,pages.size()+1);}
            var rich=new AttributedString(text);rich.addAttribute(TextAttribute.FONT,line.font());
            var wrapping=new LineBreakMeasurer(rich.getIterator(),page.glyphs.getFontRenderContext());
            while(wrapping.getPosition()<text.length()){
                int before=wrapping.getPosition();
                var next=wrapping.nextLayout(RIGHT-LEFT);
                float height=next.getAscent()+next.getDescent()+next.getLeading()+2;
                if(page.y+height>CONTENT_BOTTOM){pages.add(page.finished());page=new PageCanvas(title,pages.size()+1);}
                page.glyphs.setColor(line.font().equals(HEAD)?ACCENT:INK);
                if(pages.size()>=MAX_PAGES)throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,"This export is too long. Use the accessible booking details.");
                next.draw(page.glyphs,LEFT,page.y+next.getAscent());
                page.text.add(new Glyph(page.y+next.getAscent(),text.substring(before,wrapping.getPosition())));
                page.y+=height;
            }
            page.y+=line.after();
        }
        pages.add(page.finished());
        return pages;
    }

    private static byte[] pdf(List<Sheet> pages)throws IOException{
        var out=new ByteArrayOutputStream();var offsets=new ArrayList<Integer>();
        ascii(out,"%PDF-1.4\n");out.write(new byte[]{'%',(byte)0xAF,(byte)0xBE,(byte)0xAD,(byte)0xDE,'\n'});
        offsets.add(0);
        object(out,offsets,"<< /Type /Catalog /Pages 2 0 R >>");
        var kids=new StringBuilder();
        for(int p=0;p<pages.size();p++)kids.append(3+p*3).append(" 0 R ");
        object(out,offsets,"<< /Type /Pages /Count "+pages.size()+" /Kids ["+kids+"] >>");
        for(int p=0;p<pages.size();p++){
            int n=3+p*3;
            object(out,offsets,"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /XObject << /Sheet "
                    +(n+2)+" 0 R >> /Font << /F1 << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> >> >> /Contents "+(n+1)+" 0 R >>");
            var sheet=pages.get(p);
            var commands=new StringBuilder("q\n595 0 0 842 0 0 cm\n/Sheet Do\nQ\nBT /F1 11 Tf 3 Tr\n");
            for(var line:sheet.text()){
                var encoded=java.util.HexFormat.of().formatHex(line.text().getBytes(StandardCharsets.UTF_16BE));
                commands.append("1 0 0 1 43 ").append(Math.round(842-(line.top()*842/HEIGHT))).append(" Tm ")
                        .append("/Span << /ActualText <FEFF").append(encoded).append("> >> BDC (text) Tj EMC\n");
            }
            commands.append("ET\n");
            stream(out,offsets,"",commands.toString().getBytes(StandardCharsets.US_ASCII));
            stream(out,offsets,"/Type /XObject /Subtype /Image /Width "+WIDTH+" /Height "+HEIGHT+
                    " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode",sheet.image());
        }
        int xref=out.size();ascii(out,"xref\n0 "+offsets.size()+"\n0000000000 65535 f \n");
        for(int i=1;i<offsets.size();i++)ascii(out,String.format(Locale.ROOT,"%010d 00000 n \n",offsets.get(i)));
        ascii(out,"trailer\n<< /Size "+offsets.size()+" /Root 1 0 R >>\nstartxref\n"+xref+"\n%%EOF\n");
        return out.toByteArray();
    }
    private static void object(ByteArrayOutputStream out,List<Integer> offsets,String body){
        int id=offsets.size();offsets.add(out.size());ascii(out,id+" 0 obj\n"+body+"\nendobj\n");
    }
    private static void stream(ByteArrayOutputStream out,List<Integer> offsets,String keys,byte[] body)throws IOException{
        int id=offsets.size();offsets.add(out.size());ascii(out,id+" 0 obj\n<< "+keys+" /Length "+body.length+" >>\nstream\n");
        out.write(body);ascii(out,"\nendstream\nendobj\n");
    }
    private static void ascii(ByteArrayOutputStream out,String value){out.writeBytes(value.getBytes(StandardCharsets.US_ASCII));}
}
