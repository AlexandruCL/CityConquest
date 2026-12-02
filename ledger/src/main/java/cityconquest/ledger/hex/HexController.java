package cityconquest.ledger.hex;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Any authenticated caller, both modes (SecurityConfig's anyRequest().authenticated()). */
@RestController
class HexController {
    private final HexService hexes;

    HexController(HexService hexes) {
        this.hexes = hexes;
    }

    @GetMapping("/internal/hexes/{h3}")
    HexService.HexView get(@PathVariable String h3) {
        if (!ResyncHex.H3.matcher(h3).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "h3 must match " + ResyncHex.H3.pattern());
        }
        return hexes.find(h3);
    }
}
