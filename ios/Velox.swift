import UIKit
import WebKit
import UniformTypeIdentifiers

@main
final class Velox: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        let w = UIWindow(frame: UIScreen.main.bounds)
        w.tintColor = UIColor(red: 0.42, green: 0.25, blue: 0.82, alpha: 1)
        w.rootViewController = UINavigationController(rootViewController: Browser())
        window = w
        w.makeKeyAndVisible()
        return true
    }
}

final class Page {
    let web = WKWebView()
    var image: UIImage?
    var title: String { web.title.flatMap { $0.isEmpty ? nil : $0 } ?? web.url?.host ?? "New tab" }
    func capture(_ then: @escaping () -> Void = {}) {
        guard web.window != nil, web.bounds.width > 0, web.url != nil else { then(); return }
        let config = WKSnapshotConfiguration()
        config.snapshotWidth = 170
        let url = web.url
        web.takeSnapshot(with: config) { [weak self] shot, _ in
            if let shot, self?.web.url == url { self?.image = shot }
            then()
        }
    }
}

final class Browser: UIViewController, WKNavigationDelegate, WKUIDelegate, UITextFieldDelegate {
    var pages = [Page()]
    var index = 0
    var current: Page { pages[index] }
    let bar = UITextField()
    private let progressLine = UIProgressView(progressViewStyle: .bar)
    private var progressObserver: NSKeyValueObservation?
    private var loadingObserver: NSKeyValueObservation?
    private func updateProgress() {
        progressLine.isHidden = !current.web.isLoading || current.web.estimatedProgress >= 1
        progressLine.progress = max(0.04, Float(current.web.estimatedProgress))
    }
    let files = Files()
    let tabs = UIBarButtonItem()
    let downloads = UIBarButtonItem()
    let welcome = UILabel()
    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        bar.borderStyle = .roundedRect
        bar.placeholder = "Search or enter address"
        bar.autocapitalizationType = .none
        bar.autocorrectionType = .no
        bar.returnKeyType = .go
        bar.keyboardType = .webSearch
        bar.clearButtonMode = .whileEditing
        bar.frame = CGRect(x: 0,y: 0,width: 700,height: 34)
        bar.delegate = self
        navigationItem.titleView = bar
        navigationItem.rightBarButtonItem = UIBarButtonItem(image: UIImage(systemName:"arrow.clockwise"),style:.plain,target:self,action:#selector(refreshPage))
        navigationController?.isToolbarHidden = false
        let space = { UIBarButtonItem(barButtonSystemItem:.flexibleSpace,target:nil,action:nil) }
        func button(_ symbol: String, _ action: Selector) -> UIBarButtonItem {
            UIBarButtonItem(image:UIImage(systemName:symbol),style:.plain,target:self,action:action)
        }
        tabs.target = self
        tabs.action = #selector(showTabs)
        downloads.image = UIImage(systemName:"arrow.down.circle")
        downloads.target = self
        downloads.action = #selector(showFiles)
        downloads.accessibilityLabel = "Downloads"
        toolbarItems = [button("chevron.left",#selector(back)),space(),button("chevron.right",#selector(forward)),space(),
                        button("plus",#selector(newTab)),space(),tabs,space(),downloads,space(),button("square.and.arrow.up",#selector(share))]
        welcome.text = "Velox"
        welcome.font = .systemFont(ofSize:48,weight:.bold)
        welcome.textAlignment = .center
        welcome.textColor = view.tintColor
        view.addSubview(welcome)
        progressLine.progressTintColor = .systemBlue
        progressLine.trackTintColor = .clear
        progressLine.isUserInteractionEnabled = false
        view.addSubview(progressLine)
        files.changed = { [weak self] count in
            self?.downloads.image = UIImage(systemName:count > 0 ? "arrow.down.circle.fill" : "arrow.down.circle")
        }
        display()
    }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        welcome.frame = view.bounds
        current.web.frame = view.safeAreaLayoutGuide.layoutFrame
        progressLine.frame = CGRect(x: current.web.frame.minX, y: current.web.frame.minY, width: current.web.frame.width, height: 2)
    }
    func display() {
        for p in pages where p !== current { p.web.removeFromSuperview() }
        let web = current.web
        progressObserver = web.observe(\.estimatedProgress, options: [.initial, .new]) { [weak self] _,_ in
            DispatchQueue.main.async { self?.updateProgress() }
        }
        loadingObserver = web.observe(\.isLoading, options: [.new]) { [weak self] _,_ in
            DispatchQueue.main.async { self?.updateProgress() }
        }
        web.navigationDelegate = self
        web.uiDelegate = self
        web.allowsBackForwardNavigationGestures = true
        view.insertSubview(web, belowSubview:welcome)
        welcome.isHidden = web.url != nil || web.isLoading
        welcome.isUserInteractionEnabled = false
        view.setNeedsLayout()
        bar.text = web.url?.absoluteString
        tabs.title = "▢ " + String(pages.count)
        tabs.accessibilityLabel = "Tabs, " + String(pages.count)
    }
    @objc func back() { current.web.goBack() }
    @objc func forward() { current.web.goForward() }
    @objc func refreshPage() { current.web.reload() }
    @objc func newTab() {
        current.capture()
        pages.append(Page())
        index = pages.count - 1
        display()
        bar.becomeFirstResponder()
    }
    @objc func share() {
        guard let url = current.web.url else {return}
        let sheet = UIActivityViewController(activityItems:[url],applicationActivities:nil)
        sheet.popoverPresentationController?.barButtonItem = toolbarItems?.last
        present(sheet,animated:true)
    }
    @objc func showTabs() {
        view.endEditing(true)
        let grid = TabGrid()
        grid.browser = self
        current.capture { [weak grid] in grid?.collectionView.reloadData() }
        present(UINavigationController(rootViewController:grid),animated:true)
    }
    @objc func showFiles() {
        view.endEditing(true)
        if let nav = files.navigationController { present(nav,animated:true) }
        else { present(UINavigationController(rootViewController:files),animated:true) }
    }
    func textFieldDidBeginEditing(_ textField:UITextField) { textField.selectAll(nil) }
    func textFieldShouldReturn(_ textField:UITextField) -> Bool {
        let s = (bar.text ?? "").trimmingCharacters(in:.whitespacesAndNewlines)
        guard !s.isEmpty else {return false}
        var search = URLComponents(string:"https://www.google.com/search")!
        search.queryItems = [URLQueryItem(name:"q",value:s)]
        let candidate = URL(string:s.contains("://") ? s : "https://" + s)
        let valid = candidate?.host?.contains(".")==true && !s.contains(" ") && ["http","https"].contains(candidate?.scheme?.lowercased() ?? "")
        guard let url = valid ? candidate : search.url else {return false}
        current.web.load(URLRequest(url:url))
        bar.resignFirstResponder()
        return true
    }
    func webView(_ webView:WKWebView,didStartProvisionalNavigation navigation:WKNavigation!) {
        if webView === current.web {welcome.isHidden = true}
    }
    func webView(_ webView:WKWebView,didCommit navigation:WKNavigation!) {
        pages.first{$0.web === webView}?.image = nil
        if webView === current.web && !bar.isEditing {bar.text = webView.url?.absoluteString}
    }
    func webView(_ webView:WKWebView,didFinish navigation:WKNavigation!) {
        guard webView === current.web else {return}
        if !bar.isEditing {bar.text = webView.url?.absoluteString}
        current.capture()
    }
    func webView(_ webView:WKWebView,didFailProvisionalNavigation navigation:WKNavigation!,withError error:Error){
        if (error as NSError).code == NSURLErrorCancelled || (error as NSError).code == 102 || presentedViewController != nil {return}
        let alert = UIAlertController(title:"Could not load page",message:error.localizedDescription,preferredStyle:.alert)
        alert.addAction(UIAlertAction(title:"Close",style:.cancel))
        present(alert,animated:true)
    }
    func webView(_ webView:WKWebView,decidePolicyFor action:WKNavigationAction,decisionHandler:@escaping (WKNavigationActionPolicy)->Void){
        if action.shouldPerformDownload {decisionHandler(.download);return}
        if action.targetFrame == nil && action.navigationType == .linkActivated {
            decisionHandler(.cancel)
            newTab()
            bar.resignFirstResponder()
            current.web.load(action.request)
            return
        }
        decisionHandler(.allow)
    }
    func webView(_ webView:WKWebView,decidePolicyFor response:WKNavigationResponse,decisionHandler:@escaping (WKNavigationResponsePolicy)->Void){
        let header = (response.response as? HTTPURLResponse)?.value(forHTTPHeaderField:"Content-Disposition") ?? ""
        decisionHandler(!response.canShowMIMEType || header.lowercased().hasPrefix("attachment") ? .download : .allow)
    }
    func webView(_ webView:WKWebView,navigationAction:WKNavigationAction,didBecome download:WKDownload){receive(download)}
    func webView(_ webView:WKWebView,navigationResponse:WKNavigationResponse,didBecome download:WKDownload){receive(download)}
    func receive(_ download:WKDownload){
        files.start(download)
        if presentedViewController == nil {showFiles()}
    }
}

final class TabGrid:UICollectionViewController {
    weak var browser: Browser?
    let grid = UICollectionViewFlowLayout()
    init(){super.init(collectionViewLayout:grid)}
    required init?(coder:NSCoder){fatalError()}
    override func viewDidLoad(){
        super.viewDidLoad()
        title = "Tabs"
        collectionView.backgroundColor = .systemGroupedBackground
        collectionView.register(UICollectionViewCell.self,forCellWithReuseIdentifier:"page")
        grid.sectionInset = UIEdgeInsets(top:12,left:12,bottom:12,right:12)
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem:.add,target:self,action:#selector(add))
    }
    @objc func add(){dismiss(animated:true){[weak browser] in browser?.newTab()}}
    override func viewDidLayoutSubviews(){
        super.viewDidLayoutSubviews()
        grid.itemSize = CGSize(width:floor((collectionView.bounds.width-36)/2),height:238)
    }
    override func collectionView(_ cv:UICollectionView,numberOfItemsInSection section:Int)->Int{browser?.pages.count ?? 0}
    override func collectionView(_ cv:UICollectionView,cellForItemAt path:IndexPath)->UICollectionViewCell{
        let cell = cv.dequeueReusableCell(withReuseIdentifier:"page",for:path)
        guard let browser else {return cell}
        let page = browser.pages[path.item]
        cell.contentView.subviews.forEach{$0.removeFromSuperview()}
        cell.backgroundColor = .secondarySystemGroupedBackground
        cell.layer.cornerRadius = 15
        cell.clipsToBounds = true
        cell.layer.borderWidth = path.item == browser.index ? 2 : 0
        cell.layer.borderColor = view.tintColor.cgColor
        let label = UILabel(frame:CGRect(x:10,y:6,width:cell.bounds.width-50,height:42))
        label.font = .systemFont(ofSize:13,weight:.medium)
        label.numberOfLines = 2
        label.text = page.title
        let close = UIButton(type:.close)
        close.frame = CGRect(x:cell.bounds.width-40,y:6,width:36,height:40)
        close.addAction(UIAction{[weak self, weak page] _ in
            guard let b = self?.browser, let i = b.pages.firstIndex(where:{$0 === page}) else{return}
            b.pages.remove(at:i).web.removeFromSuperview()
            if b.pages.isEmpty {b.pages = [Page()]}
            b.index = min(b.pages.count-1,b.index > i ? b.index-1 : b.index)
            b.display()
            self?.collectionView.reloadData()
        },for:.touchUpInside)
        let image = UIImageView(frame:CGRect(x:0,y:55,width:cell.bounds.width,height:154))
        image.contentMode = page.image == nil ? .center : .scaleAspectFill
        image.clipsToBounds = true
        image.image = page.image ?? UIImage(systemName:"globe")
        let host = UILabel(frame:CGRect(x:8,y:209,width:cell.bounds.width-16,height:26))
        host.font = .preferredFont(forTextStyle:.caption2)
        host.textColor = .secondaryLabel
        host.text = page.web.url?.host
        [label,close,image,host].forEach{cell.contentView.addSubview($0)}
        return cell
    }
    override func collectionView(_ cv:UICollectionView,didSelectItemAt path:IndexPath){
        browser?.index = path.item
        browser?.display()
        dismiss(animated:true)
    }
}

final class Files:UITableViewController,WKDownloadDelegate {
    let folder = FileManager.default.urls(for:.documentDirectory,in:.userDomainMask)[0]
    var active = [WKDownload]()
    var targets = [ObjectIdentifier:URL]()
    var saved = [URL]()
    var changed:((Int)->Void)?
    var timer:Timer?
    override func viewDidLoad(){
        super.viewDidLoad()
        title = "Downloads"
        navigationItem.rightBarButtonItem = UIBarButtonItem(barButtonSystemItem:.done,target:self,action:#selector(close))
    }
    @objc func close(){dismiss(animated:true)}
    override func viewWillAppear(_ animated:Bool){
        super.viewWillAppear(animated)
        refresh()
        timer = Timer.scheduledTimer(withTimeInterval:1,repeats:true){[weak self] _ in
            if self?.active.isEmpty == false {self?.tableView.reloadData()}
        }
    }
    override func viewDidDisappear(_ animated:Bool){super.viewDidDisappear(animated);timer?.invalidate()}
    func refresh(){
        saved = ((try? FileManager.default.contentsOfDirectory(at:folder,includingPropertiesForKeys:nil,options:.skipsHiddenFiles)) ?? [])
            .filter{!targets.values.contains($0)}.sorted{$0.lastPathComponent < $1.lastPathComponent}
        if isViewLoaded {tableView.reloadData()}
        changed?(active.count)
    }
    func start(_ download:WKDownload){active.append(download);download.delegate = self;refresh()}
    func download(_ download:WKDownload,decideDestinationUsing response:URLResponse,suggestedFilename:String,completionHandler:@escaping(URL?)->Void){
        var name = (suggestedFilename as NSString).lastPathComponent
        if name.isEmpty || name.hasPrefix(".") || name.contains("/") {name = "Download"}
        var url = folder.appendingPathComponent(name)
        var n = 1
        while FileManager.default.fileExists(atPath:url.path) || targets.values.contains(url){
            url = folder.appendingPathComponent("\(n)-"+name)
            n += 1
        }
        targets[ObjectIdentifier(download)] = url
        completionHandler(url)
        refresh()
    }
    func downloadDidFinish(_ download:WKDownload){
        active.removeAll{$0 === download}
        targets.removeValue(forKey:ObjectIdentifier(download))
        refresh()
    }
    func download(_ download:WKDownload,didFailWithError error:Error,resumeData:Data?){
        downloadDidFinish(download)
        guard viewIfLoaded?.window != nil else{return}
        let a = UIAlertController(title:"Download interrupted",message:error.localizedDescription,preferredStyle:.alert)
        if let data = resumeData, let web = download.webView {
            a.addAction(UIAlertAction(title:"Resume",style:.default){[weak self] _ in
                web.resumeDownload(fromResumeData:data){d in self?.start(d)}
            })
        }
        a.addAction(UIAlertAction(title:"Close",style:.cancel))
        present(a,animated:true)
    }
    override func tableView(_ tableView:UITableView,numberOfRowsInSection section:Int)->Int{active.count + saved.count}
    override func tableView(_ tableView:UITableView,cellForRowAt path:IndexPath)->UITableViewCell{
        let cell = UITableViewCell(style:.subtitle,reuseIdentifier:nil)
        if path.row < active.count {
            let d = active[path.row]
            cell.textLabel?.text = targets[ObjectIdentifier(d)]?.lastPathComponent ?? "Starting download"
            cell.detailTextLabel?.text = d.progress.localizedDescription
            cell.imageView?.image = UIImage(systemName:"arrow.down.circle")
        } else {
            let url = saved[path.row-active.count]
            cell.textLabel?.text = url.lastPathComponent
            let bytes = (try? url.resourceValues(forKeys:[.fileSizeKey]).fileSize) ?? 0
            cell.detailTextLabel?.text = ByteCountFormatter.string(fromByteCount:Int64(bytes),countStyle:.file)
            cell.imageView?.image = UIImage(systemName:"doc")
            cell.accessoryType = .disclosureIndicator
        }
        return cell
    }
    override func tableView(_ tableView:UITableView,didSelectRowAt path:IndexPath){
        tableView.deselectRow(at:path,animated:true)
        guard path.row >= active.count else{return}
        let share = UIActivityViewController(activityItems:[saved[path.row-active.count]],applicationActivities:nil)
        share.popoverPresentationController?.sourceView = tableView.cellForRow(at:path)
        present(share,animated:true)
    }
    override func tableView(_ tableView:UITableView,commit style:UITableViewCell.EditingStyle,forRowAt path:IndexPath){
        guard style == .delete else{return}
        if path.row < active.count {
            let d = active[path.row]
            d.cancel{[weak self] _ in self?.downloadDidFinish(d)}
        }else{
            try? FileManager.default.removeItem(at:saved[path.row-active.count])
            refresh()
        }
    }
}
