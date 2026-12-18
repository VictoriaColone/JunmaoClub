package cn.normanclub.business;

import cn.normanclub.common.ApiException;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import static cn.normanclub.common.ApiException.require;

/** Only the compressed JPEG produced by the editor is accepted. Discard metadata on both images. */
final class BannerImage {
    private static final String PREFIX="data:image/jpeg;base64,";
    static byte[] decode(String input,boolean cover){
        int limit=(cover?128:420)*1024;
        require(input.startsWith(PREFIX)&&input.length()<=PREFIX.length()+(limit+2)/3*4,400,"请上传符合尺寸要求的图片");
        try {
            byte[] data=Base64.getDecoder().decode(input.substring(PREFIX.length()));
            require(data.length>=4&&data.length<=limit&&data[data.length-2]==(byte)255&&data[data.length-1]==(byte)217,
                    400,"图片不完整或文件过大");
            try(var stream=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))){
                var reader=ImageIO.getImageReadersByFormatName("JPEG").next();
                try{
                    reader.setInput(stream,true,true);
                    int width=reader.getWidth(0),height=reader.getHeight(0);
                    require(width>0&&height>0&&width<=1440&&height<=(cover?720:9600)
                        &&(long)width*height<=8_000_000,400,"图片尺寸超出限制");
                    var image=reader.read(0);
                    var rgb=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                    var g=rgb.createGraphics();
                    try{g.drawImage(image,0,0,null);}finally{g.dispose();}
                    var bytes=new ByteArrayOutputStream();
                    try(var out=new MemoryCacheImageOutputStream(bytes)){
                        require(ImageIO.write(rgb,"JPEG",out),400,"图片处理失败");
                    }
                    require(bytes.size()<=2*1024*1024,400,"图片过大，请压缩后上传");
                    return bytes.toByteArray();
                }finally{reader.dispose();}
            }
        }catch(IllegalArgumentException|IOException ex){
            throw new ApiException(400,"图片格式无效，请重新选择");
        }
    }
}
