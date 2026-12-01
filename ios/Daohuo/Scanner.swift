import SwiftUI
import AVFoundation

struct CameraScanner: UIViewControllerRepresentable {
    let found: (String) -> Void
    func makeUIViewController(context: Context) -> ScanController { ScanController(found: found) }
    func updateUIViewController(_ vc: ScanController, context: Context) {}
}

final class ScanController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    private let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "receipt.camera")
    private let found: (String) -> Void
    private let message = UILabel()
    private var preview: AVCaptureVideoPreviewLayer?
    private var active = false
    init(found: @escaping (String)->Void) { self.found=found; super.init(nibName:nil,bundle:nil) }
    required init?(coder: NSCoder) { fatalError() }
    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        let layer = AVCaptureVideoPreviewLayer(session:session)
        layer.videoGravity = .resizeAspectFill
        view.layer.addSublayer(layer)
        preview = layer
        message.text="将商品条码放在画面中央"
        message.textAlignment = .center
        message.textColor = .white
        message.backgroundColor = UIColor.black.withAlphaComponent(0.65)
        message.numberOfLines=0
        view.addSubview(message)
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        preview?.frame=view.bounds
        message.frame=CGRect(x:12,y:view.safeAreaInsets.top+20,width:view.bounds.width-24,height:75)
    }
    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated); active=true
        AVCaptureDevice.requestAccess(for:.video) { [weak self] allowed in
            DispatchQueue.main.async {
                guard let self, self.active else { return }
                guard allowed else { self.message.text="相机权限未开启。可返回输入条码，或到系统设置允许相机。";return }
                self.queue.async { self.startCamera() }
            }
        }
    }
    private func startCamera() {
        do {
            if session.inputs.isEmpty {
                guard let camera=AVCaptureDevice.default(for:.video) else { throw Issue("没有可用的相机") }
                let input=try AVCaptureDeviceInput(device:camera)
                let output=AVCaptureMetadataOutput()
                session.beginConfiguration()
                defer {session.commitConfiguration()}
                guard session.canAddInput(input) else {throw Issue("无法打开相机")}
                session.addInput(input)
                guard session.canAddOutput(output) else {session.removeInput(input);throw Issue("无法读取相机画面")}
                session.addOutput(output)
                output.setMetadataObjectsDelegate(self,queue:.main)
                let formats:[AVMetadataObject.ObjectType]=[.ean13,.ean8,.upce,.code128,.code39,.code93,.itf14,.interleaved2of5]
                output.metadataObjectTypes=formats.filter{output.availableMetadataObjectTypes.contains($0)}
            }
            session.startRunning()
        } catch {DispatchQueue.main.async {self.message.text=error.localizedDescription+"。可返回手动输入。"}}
    }
    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated);active=false
        queue.async {self.session.stopRunning()}
    }
    func metadataOutput(_ output: AVCaptureMetadataOutput,didOutput metadataObjects:[AVMetadataObject],from connection:AVCaptureConnection){
        guard active,let value=(metadataObjects.first as? AVMetadataMachineReadableCodeObject)?.stringValue else{return}
        active=false
        found(value)
    }
}
