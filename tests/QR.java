import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.io.File;
import javax.imageio.ImageIO;

// Run after Slate --test-qr, with ZXing core on the classpath.
class QR {
    public static void main(String[] args) throws Exception {
        var image = ImageIO.read(new File("build/test-qr.png"));
        int w = image.getWidth(), h = image.getHeight();
        var pixels = new RGBLuminanceSource(w, h, image.getRGB(0, 0, w, h, null, 0, w));
        var result = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(pixels)));
        if (!result.getText().equals("slate:2:192.0.2.1:AAAAAAAAAAAAAAAAAAAAAA"))
            throw new AssertionError("Unexpected QR payload");
        System.out.println("PASS: Mac QR decoded by ZXing");
    }
}
