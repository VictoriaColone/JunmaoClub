package cn.normanclub.business;

import cn.normanclub.common.ApiException;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import static cn.normanclub.common.ApiException.require;

/** Only compressed JPEGs produced by the editors are accepted. Discard metadata. */
final class BannerImage {
    private static final String PREFIX="data:image/jpeg;base64,";
    static byte[] decode(String input,boolean cover){
        return decode(input,(cover?128:420)*1024,cover?720:9600,false,false);
    }
    static byte[] decodeShare(String input){
        return decode(input,420*1024,800,true,false);
    }
    static byte[] decodeProduct(String input){
        return decode(input,45*1024,640,false,true);
    }
    private static byte[] decode(String input,int limit,int maxHeight,boolean share,boolean square){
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
                    require(width>0&&height>0&&width<=1440&&height<=maxHeight
                        &&(long)width*height<=8_000_000,400,"图片尺寸超出限制");
                    if(square)require(width==height,400,"商品封面请使用正方形图片");
                    if(share)require(width<=1000&&Math.abs(width*4-height*5)<=5,400,"分享封面请使用 5:4 横图");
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
