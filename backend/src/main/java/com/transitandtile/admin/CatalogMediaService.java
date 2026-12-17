package com.transitandtile.admin;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;
import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CatalogMediaService {
    public record Asset(String key,String url,String alt,int position,long version) {}
    public record Bytes(String contentType,byte[] body) {}
    private static final int FILE_LIMIT=5*1024*1024;
    private final JdbcTemplate jdbc;
    private final AdminCatalogService catalogue;
    private final AuditWriter audit;
    CatalogMediaService(JdbcTemplate jdbc,AdminCatalogService catalogue,AuditWriter audit){this.jdbc=jdbc;this.catalogue=catalogue;this.audit=audit;}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Asset upload(long actor,Long hotel,Long room,long version,MultipartFile incoming,String alt,int position,String reason){
        if((hotel==null)==(room==null)||alt==null||alt.isBlank()||alt.length()>180||position<0||position>49)
            throw AdminErrors.invalid("Choose exactly one owner, descriptive alt text, and a position from 0–49.");
        // Decode and re-encode before holding a catalogue lock.
        Bytes image=decode(incoming);
        long owner=hotel!=null?hotel:room;
        long actual=hotel!=null?catalogue.lockHotel(owner):catalogue.lockRoom(owner);
        AdminCatalogService.expected(actual,version);
        String key=UUID.randomUUID().toString().replace("-","");
        String path="/api/v1/catalog-media/"+key;
        jdbc.update("INSERT INTO catalog_media(media_key,content_type,encoded_image) VALUES (?,?,?)",key,image.contentType,image.body);
        jdbc.update("INSERT INTO catalog_asset(hotel_id,room_type_id,object_key,alt_text,position) VALUES (?,?,?,?,?)",
                hotel,room,path,alt.strip(),position);
        jdbc.update(hotel!=null?"UPDATE hotel SET version=version+1 WHERE hotel_id=?":
                "UPDATE room_type SET version=version+1 WHERE room_type_id=?",owner);
        var asset=new Asset(key,path,alt.strip(),position,actual+1);
        audit.write(actor,"ADD_CATALOG_IMAGE",hotel!=null?"HOTEL":"ROOM",Long.toString(owner),null,asset,reason);
        return asset;
    }

    @Transactional(readOnly=true)
    public Bytes read(String key,boolean staff){
        if(!key.matches("[a-f0-9]{32}"))throw AdminErrors.missing("Photo");
        String sql="""
            SELECT m.content_type,m.encoded_image FROM catalog_media m
            JOIN catalog_asset a ON a.object_key=? AND a.active=TRUE
            LEFT JOIN room_type r ON a.room_type_id=r.room_type_id
            JOIN hotel h ON h.hotel_id=COALESCE(a.hotel_id,r.hotel_id)
            WHERE m.media_key=?
            """;
        if(!staff)sql+=" AND h.active=TRUE AND (r.room_type_id IS NULL OR r.active=TRUE)";
        return jdbc.query(sql,(rs,n)->new Bytes(rs.getString(1),rs.getBytes(2)),"/api/v1/catalog-media/"+key,key)
                .stream().findFirst().orElseThrow(()->AdminErrors.missing("Photo"));
    }

    private static Bytes decode(MultipartFile file) {
        if(file.isEmpty()) throw AdminErrors.invalid("Choose a JPEG or PNG photo.");
        if(file.getSize()>FILE_LIMIT) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Photo must be at most 5 MB.");
        try (InputStream raw=file.getInputStream(); ImageInputStream input=ImageIO.createImageInputStream(raw)) {
            if(input==null)throw unsupported();
            Iterator<ImageReader> available=ImageIO.getImageReaders(input);
            if(!available.hasNext())throw unsupported();
            var reader=available.next();
            try {
                reader.setInput(input,true,true);
                String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                boolean jpeg=format.equals("jpeg")||format.equals("jpg");
                if(!jpeg&&!format.equals("png"))throw unsupported();
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<=0||h<=0||(long)w*h>20_000_000)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Photo exceeds 20 megapixels.");
                var picture=reader.read(0);
                double ratio=Math.min(1,1600.0/Math.max(w,h));
                int width=Math.max(1,(int)(w*ratio)),height=Math.max(1,(int)(h*ratio));
                var clean=new BufferedImage(width,height,jpeg?BufferedImage.TYPE_INT_RGB:BufferedImage.TYPE_INT_ARGB);
                var graphics=clean.createGraphics();
                graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                try{graphics.drawImage(picture,0,0,width,height,null);}finally{graphics.dispose();}
                try(var bytes=new ByteArrayOutputStream()){
                    if(!ImageIO.write(clean,jpeg?"jpeg":"png",bytes))throw unsupported();
                    if(bytes.size()>FILE_LIMIT)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"Processed photo exceeds 5 MB.");
                    return new Bytes(jpeg?"image/jpeg":"image/png",bytes.toByteArray());
                }
            } finally {reader.dispose();}
        } catch(IOException|IllegalArgumentException invalid){throw unsupported();}
    }
    private static ResponseStatusException unsupported(){return new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            "Upload a valid JPEG or PNG photo. Other formats aren’t accepted in this build.");}
}
